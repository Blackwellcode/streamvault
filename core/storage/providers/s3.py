"""S3-compatible object storage (AWS, R2, B2, Wasabi, MinIO, Hetzner, ...)."""

from __future__ import annotations

import os
import threading
import urllib.parse
from typing import Iterable, Optional

from flask_babel import gettext, lazy_gettext

from core.storage.base import (
    close_quietly,
    ProgressCallback,
    ProviderField,
    RemoteObject,
    StorageConfigError,
    StorageError,
    StorageProvider,
    file_size,
    guess_mime_type,
    normalize_remote_path,
)

try:  # optional dependency: the UI/CLI explains how to install it
    import boto3
    from boto3.s3.transfer import TransferConfig
    from botocore.config import Config as BotoConfig
    from botocore.exceptions import BotoCoreError, ClientError
except Exception:  # pragma: no cover - exercised only when boto3 is missing
    boto3 = None
    TransferConfig = None
    BotoConfig = None
    BotoCoreError = Exception
    # An empty tuple keeps isinstance() checks valid when boto3 is absent.
    ClientError = ()


def _summed_progress(progress: ProgressCallback, total: int):
    """boto3 reports the bytes since the last call, from several threads."""
    lock = threading.Lock()
    done = 0

    def callback(bytes_amount):
        nonlocal done
        with lock:
            done += int(bytes_amount)
            current = done
        progress(min(total, current) if total else current, total)

    return callback


class S3Provider(StorageProvider):
    type_id = "s3"
    label = lazy_gettext("S3-compatible")
    description = lazy_gettext("AWS S3, Cloudflare R2, Backblaze B2, Wasabi, MinIO, Hetzner or any S3-compatible endpoint.")
    docs_url = "https://boto3.amazonaws.com/v1/documentation/api/latest/reference/services/s3.html"
    config_fields = (
        ProviderField("bucket", "Bucket", required=True, placeholder="streamvault-archive"),
        ProviderField("access_key", "Access Key ID", required=True, secret=True),
        ProviderField("secret_key", "Secret Access Key", type="password", required=True, secret=True),
        ProviderField(
            "region",
            "Region",
            placeholder="us-east-1 / eu-central-1 / auto",
            help=lazy_gettext("Empty = us-east-1 for AWS. Cloudflare R2 uses 'auto'; "
                 "other S3 providers use their own region."),
        ),
        ProviderField(
            "endpoint_url",
            lazy_gettext("Endpoint URL (optional)"),
            placeholder="https://<account>.r2.cloudflarestorage.com",
            help=lazy_gettext("Empty = AWS. For R2, B2, Wasabi, MinIO etc. enter the S3 endpoint."),
        ),
        ProviderField(
            "addressing_style",
            lazy_gettext("Addressing"),
            type="select",
            default="auto",
            choices=(("auto", lazy_gettext("Automatic")), ("path", "Path-Style"), ("virtual", "Virtual-Hosted")),
        ),
        ProviderField("base_path", lazy_gettext("Prefix"), default="StreamVault", placeholder="StreamVault"),
        ProviderField(
            "server_side_encryption",
            lazy_gettext("Server-side encryption"),
            type="select",
            default="",
            choices=(("", lazy_gettext("Provider default")), ("AES256", "S3 AES256"), ("aws:kms", "AWS KMS")),
        ),
    )

    def __init__(self, config: dict):
        super().__init__(config)
        self._client_obj = None

    @classmethod
    def validate_config(cls, config: dict, *, require_secrets: bool = True) -> list[str]:
        errors = super().validate_config(config, require_secrets=require_secrets)
        endpoint = str((config or {}).get("endpoint_url") or "").strip()
        if endpoint:
            parsed = urllib.parse.urlparse(endpoint)
            if parsed.scheme not in ("http", "https") or not parsed.netloc:
                errors.append(gettext("Endpoint URL must be a valid http(s) URL."))
            if parsed.username is not None or parsed.password is not None:
                errors.append(gettext(
                    "Endpoint URL must not contain credentials; "
                    "use Access Key and Secret Key."
                ))
            if parsed.query or parsed.fragment:
                errors.append(gettext("Endpoint URL must not contain a query or fragment."))
        bucket = str((config or {}).get("bucket") or "").strip()
        if bucket and ("/" in bucket or " " in bucket):
            errors.append(gettext("Bucket name contains invalid characters."))
        return errors

    def _client(self):
        if boto3 is None:
            raise StorageConfigError(
                "S3 support requires the Python package 'boto3'. "
                "Install with: pip install -r requirements.txt"
            )
        if self._client_obj is not None:
            return self._client_obj
        cfg = self.config
        bucket = str(cfg.get("bucket") or "").strip()
        access = str(cfg.get("access_key") or "").strip()
        secret = str(cfg.get("secret_key") or "").strip()
        if not bucket or not access or not secret:
            raise StorageConfigError("S3 is not fully configured (Bucket, Access Key, Secret Key).")
        addressing = str(cfg.get("addressing_style") or "auto").strip().lower()
        if addressing not in ("auto", "path", "virtual"):
            addressing = "auto"
        boto_cfg = BotoConfig(
            retries={"max_attempts": 4, "mode": "standard"},
            connect_timeout=10,
            read_timeout=120,
            signature_version="s3v4",
            s3={"addressing_style": addressing},
        )
        kwargs = {
            "aws_access_key_id": access,
            "aws_secret_access_key": secret,
            "region_name": str(cfg.get("region") or "").strip() or "us-east-1",
            "config": boto_cfg,
        }
        endpoint = str(cfg.get("endpoint_url") or "").strip()
        if endpoint:
            kwargs["endpoint_url"] = endpoint
        self._client_obj = boto3.client("s3", **kwargs)
        return self._client_obj

    def _key(self, remote_path: str) -> str:
        return normalize_remote_path(remote_path)

    def _extra_args(self) -> dict:
        args = {}
        encryption = str(self.config.get("server_side_encryption") or "").strip()
        if encryption:
            args["ServerSideEncryption"] = encryption
        return args

    @staticmethod
    def _error(action: str, exc: Exception) -> StorageError:
        if isinstance(exc, ClientError):
            error = (exc.response or {}).get("Error") or {}
            code = str(error.get("Code") or "")
            message = str(error.get("Message") or exc)
            status = (exc.response or {}).get("ResponseMetadata", {}).get("HTTPStatusCode")
            retryable = code in {"SlowDown", "RequestTimeout", "InternalError", "ServiceUnavailable"} or (
                isinstance(status, int) and status >= 500
            )
            return StorageError(
                f"{action} failed: {message}",
                provider="s3",
                status_code=status if isinstance(status, int) else None,
                retryable=retryable,
                details=code,
            )
        return StorageError(f"{action} failed: {exc}", provider="s3", retryable=True)

    def test_connection(self) -> dict:
        try:
            client = self._client()
            bucket = str(self.config.get("bucket") or "").strip()
            client.head_bucket(Bucket=bucket)
            client.list_objects_v2(Bucket=bucket, Prefix=str(self.config.get("base_path") or "").strip("/"), MaxKeys=1)
            return {"ok": True, "account": bucket, "quota": None}
        except StorageError:
            raise
        except Exception as exc:
            raise self._error("S3 connection test", exc) from exc

    def upload_file(
        self,
        local_path: str,
        remote_path: str,
        *,
        progress: Optional[ProgressCallback] = None,
    ) -> dict:
        size = file_size(local_path)
        key = self._key(remote_path)
        callback = _summed_progress(progress, size) if progress else None

        try:
            client = self._client()
            config = TransferConfig(
                multipart_threshold=64 * 1024 * 1024,
                multipart_chunksize=64 * 1024 * 1024,
                max_concurrency=4,
                use_threads=True,
            )
            extra = {"ContentType": guess_mime_type(key, "video/mp4")}
            extra.update(self._extra_args())
            client.upload_file(
                local_path,
                str(self.config.get("bucket") or "").strip(),
                key,
                ExtraArgs=extra,
                Config=config,
                Callback=callback,
            )
            return {"remote_id": key, "size": size, "checksum": "", "modified_at": ""}
        except StorageError:
            raise
        except Exception as exc:
            raise self._error("S3 upload", exc) from exc

    def download_file(
        self,
        remote_path: str,
        dest_path: str,
        *,
        progress: Optional[ProgressCallback] = None,
    ) -> dict:
        key = self._key(remote_path)
        tmp_path = f"{dest_path}.part"
        os.makedirs(os.path.dirname(os.path.abspath(dest_path)), exist_ok=True)
        callback = _summed_progress(progress, 0) if progress else None
        try:
            client = self._client()
            client.download_file(
                str(self.config.get("bucket") or "").strip(),
                key,
                tmp_path,
                Callback=callback,
            )
            os.replace(tmp_path, dest_path)
            return {"remote_id": key, "size": os.path.getsize(dest_path)}
        except StorageError:
            raise
        except Exception as exc:
            raise self._error("S3 download", exc) from exc
        finally:
            if os.path.exists(tmp_path):
                try:
                    os.remove(tmp_path)
                except OSError:
                    pass

    def open_range(self, remote_path: str, start: int, end: int) -> Iterable[bytes]:
        key = self._key(remote_path)
        try:
            client = self._client()
            response = client.get_object(
                Bucket=str(self.config.get("bucket") or "").strip(),
                Key=key,
                Range=f"bytes={max(0, int(start))}-{max(0, int(end))}",
            )
        except Exception as exc:
            raise self._error("S3 range stream", exc) from exc
        body = response.get("Body")
        if body is None:
            raise StorageError("S3 did not return a stream.", provider="s3")
        try:
            while True:
                chunk = body.read(256 * 1024)
                if not chunk:
                    break
                yield chunk
        finally:
            close_quietly(body, provider=self.type_id)

    def delete(self, remote_path: str) -> None:
        key = self._key(remote_path)
        try:
            client = self._client()
            client.delete_object(Bucket=str(self.config.get("bucket") or "").strip(), Key=key)
        except Exception as exc:
            raise self._error("S3 delete file", exc) from exc

    def list(self, prefix: str = "") -> list[RemoteObject]:
        base = normalize_remote_path(prefix) if str(prefix or "").strip() else ""
        try:
            client = self._client()
            paginator = client.get_paginator("list_objects_v2")
            kwargs = {"Bucket": str(self.config.get("bucket") or "").strip()}
            if base:
                kwargs["Prefix"] = base.rstrip("/") + "/"
            items = []
            for page in paginator.paginate(**kwargs):
                for item in page.get("Contents") or []:
                    items.append(
                        RemoteObject(
                            path=str(item.get("Key") or ""),
                            remote_id=str(item.get("Key") or ""),
                            size=int(item.get("Size") or 0),
                            modified_at=str(item.get("LastModified") or ""),
                        )
                    )
            return items
        except Exception as exc:
            raise self._error("S3 file list", exc) from exc

    def exists(self, remote_path: str, expected_size: int = 0) -> bool:
        key = self._key(remote_path)
        try:
            client = self._client()
            head = client.head_object(
                Bucket=str(self.config.get("bucket") or "").strip(),
                Key=key,
            )
        except Exception as exc:
            if isinstance(exc, ClientError):
                error = (exc.response or {}).get("Error") or {}
                code = str(error.get("Code") or "")
                status = (exc.response or {}).get("ResponseMetadata", {}).get("HTTPStatusCode")
                if code in {"404", "NoSuchKey", "NotFound"} or status == 404:
                    return False
            raise self._error("S3 existence check", exc) from exc
        expected = int(expected_size or 0)
        if expected <= 0:
            return True
        return int(head.get("ContentLength") or 0) == expected
