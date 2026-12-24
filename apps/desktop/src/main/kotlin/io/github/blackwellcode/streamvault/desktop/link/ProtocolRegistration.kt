package io.github.blackwellcode.streamvault.desktop.link

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER
import com.sun.jna.platform.win32.Win32Exception
import io.github.blackwellcode.streamvault.desktop.system.defaultLauncher
import io.github.blackwellcode.streamvault.platform.Log

/** Narrow access to `HKCU`; an empty value name is the default value of a key. */
interface UserRegistry {
    fun read(path: String, name: String): String?
    fun write(path: String, name: String, value: String)
}

class WindowsUserRegistry : UserRegistry {
    override fun read(path: String, name: String): String? = try {
        if (Advapi32Util.registryKeyExists(HKEY_CURRENT_USER, path) &&
            Advapi32Util.registryValueExists(HKEY_CURRENT_USER, path, name)
        ) {
            Advapi32Util.registryGetStringValue(HKEY_CURRENT_USER, path, name)
        } else {
            null
        }
    } catch (e: Win32Exception) {
        Log.e(TAG, "Registry value not readable: $path", e)
        null
    }

    override fun write(path: String, name: String, value: String) {
        // Also creates missing intermediate keys.
        Advapi32Util.registryCreateKey(HKEY_CURRENT_USER, path)
        Advapi32Util.registrySetStringValue(HKEY_CURRENT_USER, path, name, value)
    }

    private companion object { const val TAG = "WindowsUserRegistry" }
}

/**
 * Registers `streamvault://` for the current user (`HKCU\Software\Classes\streamvault`, no
 * admin rights). Runs on every start of the packaged app; writes only if the command differs,
 * e.g. after moving the exe. In a development start (`gradlew run`) there is no exe: do nothing.
 */
class ProtocolRegistration(
    private val registry: UserRegistry = WindowsUserRegistry(),
    private val launcher: () -> String? = ::defaultLauncher,
) {
    /** true if the protocol then points to this exe. */
    fun ensureRegistered(): Boolean {
        val exe = launcher() ?: return false
        val command = commandFor(exe)
        if (registry.read(COMMAND_PATH, "") == command && registry.read(ROOT_PATH, URL_PROTOCOL) != null) return true
        return try {
            registry.write(ROOT_PATH, "", "URL:StreamVault")
            registry.write(ROOT_PATH, URL_PROTOCOL, "")
            registry.write("$ROOT_PATH\\DefaultIcon", "", "\"$exe\",0")
            registry.write(COMMAND_PATH, "", command)
            Log.i(TAG, "Protocol ${StreamVaultLink.SCHEME}:// registered")
            true
        } catch (e: Win32Exception) {
            Log.e(TAG, "Protocol ${StreamVaultLink.SCHEME}:// cannot be registered", e)
            false
        }
    }

    companion object {
        private const val TAG = "ProtocolRegistration"
        const val ROOT_PATH = "Software\\Classes\\${StreamVaultLink.SCHEME}"
        const val COMMAND_PATH = "$ROOT_PATH\\shell\\open\\command"
        const val URL_PROTOCOL = "URL Protocol"

        fun commandFor(exe: String): String = "\"$exe\" \"%1\""
    }
}
