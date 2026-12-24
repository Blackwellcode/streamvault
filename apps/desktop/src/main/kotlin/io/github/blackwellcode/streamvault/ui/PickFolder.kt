package io.github.blackwellcode.streamvault.ui

import java.io.File
import javax.swing.JFileChooser

/** Modal folder dialog on the UI thread; null when cancelled. */
internal fun pickFolder(title: String, start: File?): File? {
    val chooser = JFileChooser(start?.takeIf { it.isDirectory }).apply {
        dialogTitle = title
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile?.takeIf { it.isDirectory } else null
}
