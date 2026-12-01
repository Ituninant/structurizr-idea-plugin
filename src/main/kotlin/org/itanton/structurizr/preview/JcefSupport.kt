package org.itanton.structurizr.preview

import com.intellij.openapi.diagnostic.ControlFlowException
import com.intellij.openapi.diagnostic.Logger
import com.intellij.ui.jcef.JBCefApp
import java.util.concurrent.CancellationException

object JcefSupport {
    private val log = Logger.getInstance(JcefSupport::class.java)

    const val UNAVAILABLE_MESSAGE =
        "<html><center><h2>Structurizr Preview</h2>" +
            "<p>The diagram preview needs the IDE's embedded browser (JCEF), which is not available here.</p>" +
            "<p>Editing, inspections and navigation are unaffected.</p></center></html>"

    fun isAvailable(): Boolean = runGuarded { JBCefApp.isSupported() } == true

    fun <T : Any> runGuarded(block: () -> T): T? =
        try {
            block()
        } catch (e: LinkageError) {
            log.warn("JCEF is unavailable in this IDE; diagram preview will be disabled", e)
            null
        } catch (e: Exception) {
            if (e is ControlFlowException || e is CancellationException) throw e
            log.warn("JCEF could not be used for the diagram preview", e)
            null
        }
}
