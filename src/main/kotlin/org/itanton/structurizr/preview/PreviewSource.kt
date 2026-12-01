package org.itanton.structurizr.preview

import com.intellij.openapi.vfs.VirtualFile

sealed interface PreviewSource {
    data class Workspace(val text: String, val file: VirtualFile, val editedFragment: VirtualFile? = null) : PreviewSource

    data class Unavailable(val message: String) : PreviewSource
}
