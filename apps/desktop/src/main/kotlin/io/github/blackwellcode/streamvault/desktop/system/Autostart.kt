package io.github.blackwellcode.streamvault.desktop.system

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER
import com.sun.jna.platform.win32.Win32Exception
import io.github.blackwellcode.streamvault.platform.Log

interface RunKey {
    fun read(name: String): String?
    fun write(name: String, value: String)
    fun delete(name: String)
}

class RegistryRunKey : RunKey {
    override fun read(name: String): String? = try {
        if (Advapi32Util.registryValueExists(HKEY_CURRENT_USER, PATH, name)) {
            Advapi32Util.registryGetStringValue(HKEY_CURRENT_USER, PATH, name)
        } else {
            null
        }
    } catch (e: Win32Exception) {
        Log.e(TAG, "Could not read Run registry value '$name'", e)
        null
    }

    override fun write(name: String, value: String) {
        try {
            Advapi32Util.registrySetStringValue(HKEY_CURRENT_USER, PATH, name, value)
        } catch (e: Win32Exception) {
            Log.e(TAG, "Could not write Run registry value '$name'", e)
            throw e
        }
    }

    override fun delete(name: String) {
        try {
            if (Advapi32Util.registryValueExists(HKEY_CURRENT_USER, PATH, name)) {
                Advapi32Util.registryDeleteValue(HKEY_CURRENT_USER, PATH, name)
            }
        } catch (e: Win32Exception) {
            Log.e(TAG, "Could not delete Run registry value '$name'", e)
            throw e
        }
    }

    private companion object {
        const val PATH = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
        const val TAG = "RegistryRunKey"
    }
}

class Autostart(
    private val key: RunKey = RegistryRunKey(),
    private val launcher: () -> String? = ::defaultLauncher
) {
    fun isAvailable(): Boolean = launcher() != null

    fun isEnabled(): Boolean {
        val currentLauncher = launcher() ?: return false
        val value = key.read(VALUE_NAME) ?: return false
        return registeredLauncher(value).equals(currentLauncher, ignoreCase = true)
    }

    fun refresh() {
        val currentLauncher = launcher() ?: return
        val value = key.read(VALUE_NAME) ?: return
        if (!registeredLauncher(value).equals(currentLauncher, ignoreCase = true)) setEnabled(true)
    }

    private fun registeredLauncher(value: String): String {
        val command = value.trimStart()
        return if (command.startsWith('"')) {
            val closingQuote = command.indexOf('"', startIndex = 1)
            if (closingQuote < 0) command.drop(1) else command.substring(1, closingQuote)
        } else {
            val argumentStart = command.indexOfFirst(Char::isWhitespace)
            if (argumentStart < 0) command else command.substring(0, argumentStart)
        }
    }

    fun setEnabled(enabled: Boolean) {
        val currentLauncher = launcher()
            ?: throw IllegalStateException("The application launcher path is unavailable")
        if (enabled) {
            key.write(VALUE_NAME, "\"$currentLauncher\" $TRAY_ARG")
        } else {
            key.delete(VALUE_NAME)
        }
    }

    companion object {
        const val TRAY_ARG = "--tray"
        const val VALUE_NAME = "StreamVault"
    }
}

fun defaultLauncher(): String? = System.getProperty("jpackage.app-path")?.takeIf { it.isNotEmpty() }
