// Adapted from the plugin "Structurizr DSL" by Jakub Jirák, Apache License 2.0 (see THIRD_PARTY_NOTICES.md).
/* Copyright 2026 Jakub Jirák. SPDX-License-Identifier: Apache-2.0 */
package ru.wildberries.intellij.structurizr.preview

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.util.Alarm
import ru.wildberries.intellij.structurizr.settings.StructurizrProjectSettings
import ru.wildberries.intellij.structurizr.settings.StructurizrSettings
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.messages.Topic
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import ru.wildberries.intellij.structurizr.preview.dsl.PreviewResult
import ru.wildberries.intellij.structurizr.preview.dsl.ViewOption
import org.cef.browser.CefBrowser
import org.cef.handler.CefLifeSpanHandlerAdapter
import java.awt.BorderLayout
import java.util.Locale
import java.awt.Color
import java.awt.Component
import javax.swing.DefaultComboBoxModel
import javax.swing.Icon
import javax.swing.JLabel
import javax.swing.JPanel

/**
 * What the preview shows. [workspace] is the file whose diagrams they are and [text] is its text: the
 * file selected in the editor or, when that is no workspace, the workspace that includes it, as such a
 * file has no diagrams of its own. [edited] is the file selected in the editor when that is another file:
 * its text as it is being edited takes the place of what is on disk. [message] says why nothing is shown.
 */
class PreviewSource private constructor(
    /** The workspace as text; null when there is nothing to show. */
    val text: String?,
    /** The file whose diagrams are shown; null when there is nothing to show. */
    val workspace: VirtualFile?,
    /** The file selected in the editor when that is not [workspace]; null when it is, and when nothing is shown. */
    val edited: VirtualFile?,
    /** Why nothing is shown; null when something is. */
    val message: String?,
) {
    companion object {
        /** The diagrams of [workspace], which is the file selected in the editor. */
        fun workspace(text: String, workspace: VirtualFile) = PreviewSource(text, workspace, null, null)

        /** The diagrams of [workspace], which includes [edited], the file selected in the editor. */
        fun fragment(text: String, workspace: VirtualFile, edited: VirtualFile) = PreviewSource(text, workspace, edited, null)

        /** Nothing, and why, in [message]. */
        fun nothing(message: String) = PreviewSource(null, null, null, message)
    }
}

/**
 * Diagram preview with a view selector, a refresh button and zoom controls, rendered in JCEF.
 *
 * The panel pulls its input from [source], which is always invoked inside a read action on a background
 * thread — never on the EDT — so callers can read documents and PSI freely. The view selector lists the
 * views defined in the workspace (or Structurizr-style default views when it defines none) and keeps the
 * selection, by key, across edits.
 */
class StructurizrPreviewPanel(
    private val project: Project,
    private val source: () -> PreviewSource?,
) : JPanel(BorderLayout()), Disposable {

    private var browser: JBCefBrowser? = null
    private val viewModel = DefaultComboBoxModel<ViewOption>()
    private val viewComboBox = ComboBox(viewModel).apply {
        toolTipText = "Views defined in this workspace"
        prototypeDisplayValue = ViewOption("", "SystemContext-001 — System")
        minimumSize = JBUI.size(80, minimumSize.height)
    }
    private val alarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, this)

    /** Key of the view the user picked; `null` until they pick one (the workspace default is used). */
    @Volatile
    private var selectedKey: String? = null
    private var updatingSelector = false

    @Volatile
    private var disposed = false

    /** Keeps pages away from the browser until its native side exists (EDT only). */
    private val pages = PageLoadGate { html -> browser?.loadHTML(html) }

    init {
        val created = if (JcefSupport.isAvailable()) JcefSupport.runGuarded { JBCefBrowser() } else null
        if (created == null) {
            add(JBLabel(JcefSupport.UNAVAILABLE_MESSAGE, JBLabel.CENTER) as Component, BorderLayout.CENTER)
        } else {
            browser = created
            Disposer.register(this, created)
            openGateWhenCreated(created)
            add(createToolbar() as Component, BorderLayout.NORTH)
            add(created.component as Component, BorderLayout.CENTER)
            showMessage("Structurizr Preview", "Open a <code>.dsl</code> file to see its diagrams.")
            viewComboBox.addActionListener {
                if (updatingSelector) return@addActionListener
                selectedKey = (viewComboBox.selectedItem as? ViewOption)?.key
                refreshNow()
            }
            project.messageBus.connect(this).subscribe(REFRESH_TOPIC, Runnable { refreshNow() })
        }
    }

    private fun createToolbar(): JPanel {
        val actions = DefaultActionGroup(
            toolbarAction("Refresh Preview", AllIcons.Actions.Refresh) { refreshNow() },
            Separator.getInstance(),
            toolbarAction("Zoom In", AllIcons.General.ZoomIn) { zoom(+0.1) },
            toolbarAction("Zoom Out", AllIcons.General.ZoomOut) { zoom(-0.1) },
            toolbarAction("Fit to Window", AllIcons.General.ActualZoom) { browser?.zoomLevel = 0.0 },
        )
        val toolbar = ActionManager.getInstance().createActionToolbar(TOOLBAR_PLACE, actions, true)
        toolbar.targetComponent = this
        return JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            border = JBUI.Borders.empty(2, 6, 2, 2)
            add(JLabel("View:"), BorderLayout.WEST)
            // The selector takes whatever width is left, so long view names never push the buttons out of sight.
            add(viewComboBox, BorderLayout.CENTER)
            add(toolbar.component, BorderLayout.EAST)
        }
    }

    private fun toolbarAction(text: String, icon: Icon, run: () -> Unit): AnAction = object : DumbAwareAction(text, null, icon) {
        override fun actionPerformed(e: AnActionEvent) = run()
        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
    }

    private fun zoom(delta: Double) {
        browser?.let { it.zoomLevel = (it.zoomLevel + delta).coerceIn(-3.0, 3.0) }
    }

    /** Forgets the view the user picked; used when the panel starts showing a different file. */
    fun resetSelection() {
        selectedKey = null
    }

    /** The page shown last, in a browser or not: what the checks of the plugin read, as they have no browser. */
    @Volatile
    internal var lastPage: String? = null
        private set

    /** How many pages were shown; for checks of the plugin, which tell one page of another by it. */
    internal var pagesShown: Int = 0
        private set

    /** The view shown with the page of [lastPage], as the selector names it; null when none is. */
    @Volatile
    internal var selectedView: String? = null
        private set

    /**
     * Re-renders after the configured delay, coalescing bursts of edits.
     * Does nothing when "Refresh preview while typing" is switched off (the Refresh button still works).
     */
    fun scheduleRefresh() {
        if (browser == null || disposed) return
        if (!StructurizrSettings.getInstance().autoRefreshPreview) return
        alarm.cancelAllRequests()
        alarm.addRequest({ refreshNow() }, StructurizrProjectSettings.getInstance(project).getEffectivePreviewDelay())
    }

    /**
     * Re-reads the source and re-renders the selected view. Safe to call from any thread.
     * Without a browser the page is only kept in [lastPage]: rendering costs little, and it is
     * what tells whether the preview would work.
     */
    fun refreshNow() {
        if (disposed) return
        val key = selectedKey
        ReadAction.nonBlocking<Pair<PreviewResult?, PreviewSource?>> {
            val input = source()
            (input?.let { DiagramRendererService.getInstance(project).render(it, key) }) to input
        }
            .expireWith(this)
            // A newer refresh cancels a running one, so an older render can never overwrite a newer one.
            .coalesceBy(this)
            .finishOnUiThread(ModalityState.any()) { (result, input) ->
                when {
                    input == null -> showMessage("Structurizr Preview", "Open a <code>.dsl</code> file to see its diagrams.")
                    input.message != null -> showMessage("Structurizr Preview", input.message)
                    result == null -> showMessage("Preview Error", "The diagram could not be rendered. See the IDE log for details.")
                    else -> apply(result, input)
                }
            }
            .submit(AppExecutorUtil.getAppExecutorService())
    }

    private fun apply(result: PreviewResult, input: PreviewSource) {
        updatingSelector = true
        try {
            val current = (0 until viewModel.size).map { viewModel.getElementAt(it) }
            if (current != result.views) {
                viewModel.removeAllElements()
                result.views.forEach { viewModel.addElement(it) }
            }
            viewModel.selectedItem = result.views.firstOrNull { it.key == result.selectedKey }
            viewComboBox.isEnabled = result.views.isNotEmpty()
        } finally {
            updatingSelector = false
        }
        selectedView = (viewComboBox.selectedItem as? ViewOption)?.label
        show(page(result.svg, input))
    }

    /** Keeps [html] as the page on show, and loads it into the browser when there is one. */
    private fun show(html: String) {
        pagesShown++
        lastPage = html
        if (browser != null) pages.show(html)
    }

    /**
     * Opens [pages] once the native browser exists (see [PageLoadGate] for why loads wait). If the
     * handler cannot be registered, pages are loaded straight away as before rather than never.
     */
    private fun openGateWhenCreated(browser: JBCefBrowser) {
        val registered = JcefSupport.runGuarded {
            browser.jbCefClient.addLifeSpanHandler(object : CefLifeSpanHandlerAdapter() {
                override fun onAfterCreated(cefBrowser: CefBrowser?) {
                    ApplicationManager.getApplication().invokeLater({ pages.browserCreated() }, ModalityState.any()) { disposed }
                }
            }, browser.cefBrowser)
        }
        if (registered == null) pages.browserCreated()
    }

    /** The page with the [body], the diagram, and for a file that a workspace includes a line saying which workspace's diagrams they are. */
    private fun page(body: String, input: PreviewSource): String {
        val bg = hex(UIUtil.getPanelBackground())
        val fg = hex(UIUtil.getLabelForeground())
        val note = input.edited?.let { edited ->
            val workspace = input.workspace ?: return@let ""
            fun name(file: VirtualFile) = StringUtil.escapeXmlEntities(DiagramRendererService.pathInProject(file, project))
            """<div class="note">Diagrams of the workspace <code>${name(workspace)}</code>, which includes <code>${name(edited)}</code></div>"""
        }.orEmpty()
        return """<!DOCTYPE html><html><head><meta charset="UTF-8"><style>
            html,body{margin:0;padding:0;background:$bg}
            .note{font:12px -apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;color:$fg;text-align:center;padding:8px 12px 0}
            .note code{padding:1px 5px;border-radius:4px;background:rgba(127,127,127,.2)}
            .wrap{padding:12px}
            .card{background:#fff;border-radius:8px;box-shadow:0 2px 10px rgba(0,0,0,.25);overflow:hidden;line-height:0;
                  width:fit-content;max-width:100%;margin:0 auto}
            /* Fit to the window by default; the zoom buttons enlarge it (the page then scrolls). */
            svg{display:block;max-width:100%;height:auto}
            </style></head><body>$note<div class="wrap"><div class="card">$body</div></div></body></html>"""
    }

    private fun showMessage(title: String, html: String) {
        selectedView = null
        val bg = hex(UIUtil.getPanelBackground())
        val fg = hex(UIUtil.getLabelForeground())
        show(
            """<!DOCTYPE html><html><head><meta charset="UTF-8"><style>
            body{font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;display:flex;justify-content:center;
                 align-items:center;height:100vh;margin:0;background:$bg;color:$fg}
            .box{text-align:center;padding:${JBUI.scale(32)}px} h3{margin-bottom:12px}
            code{padding:1px 6px;border-radius:4px;background:rgba(127,127,127,.2)}
            </style></head><body><div class="box"><h3>$title</h3><p>$html</p></div></body></html>"""
        )
    }

    private fun hex(c: Color): String = String.format(Locale.ROOT, "#%02x%02x%02x", c.red, c.green, c.blue)

    override fun dispose() {
        disposed = true
        browser = null
    }

    companion object {
        private const val TOOLBAR_PLACE = "StructurizrPreviewToolbar"

        /** Published by the "Refresh Structurizr Preview" action; every open preview re-renders. */
        @JvmField
        val REFRESH_TOPIC: Topic<Runnable> = Topic.create("Structurizr preview refresh", Runnable::class.java)

        /** Asks every open preview of [project] to re-render. */
        fun refreshAll(project: Project) {
            ApplicationManager.getApplication().invokeLater({
                if (!project.isDisposed) project.messageBus.syncPublisher(REFRESH_TOPIC).run()
            }, ModalityState.any())
        }
    }
}
