package org.itanton.structurizr.preview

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
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.messages.Topic
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import org.cef.browser.CefBrowser
import org.cef.handler.CefLifeSpanHandlerAdapter
import org.itanton.structurizr.files.pathInProject
import org.itanton.structurizr.preview.dsl.PreviewResult
import org.itanton.structurizr.preview.dsl.ViewOption
import org.itanton.structurizr.settings.StructurizrProjectSettings
import org.itanton.structurizr.settings.StructurizrSettings
import java.awt.BorderLayout
import java.awt.Color
import java.util.Locale
import javax.swing.DefaultComboBoxModel
import javax.swing.Icon
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.Timer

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
    private val refreshTimer = Timer(0) { refreshNow() }.apply { isRepeats = false }

    @Volatile
    private var selectedKey: String? = null
    private var updatingSelector = false

    @Volatile
    private var disposed = false

    private val pages = PageLoadGate { html -> browser?.loadHTML(html) }

    init {
        val created = if (JcefSupport.isAvailable()) JcefSupport.runGuarded { JBCefBrowser() } else null
        if (created == null) {
            add(JBLabel(JcefSupport.UNAVAILABLE_MESSAGE, JBLabel.CENTER), BorderLayout.CENTER)
        } else {
            browser = created
            Disposer.register(this, created)
            openGateWhenCreated(created)
            add(createToolbar(), BorderLayout.NORTH)
            add(created.component, BorderLayout.CENTER)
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

    fun resetSelection() {
        selectedKey = null
    }

    @Volatile
    internal var lastPage: String? = null
        private set

    internal var pagesShown: Int = 0
        private set

    @Volatile
    internal var selectedView: String? = null
        private set

    fun scheduleRefresh() {
        val application = ApplicationManager.getApplication()
        if (application.isDispatchThread) {
            restartRefreshTimer()
        } else {
            application.invokeLater(::restartRefreshTimer, ModalityState.any()) { disposed }
        }
    }

    private fun restartRefreshTimer() {
        if (disposed || browser == null || !StructurizrSettings.getInstance().autoRefreshPreview) return
        refreshTimer.initialDelay = StructurizrProjectSettings.getInstance(project).effectivePreviewDelayMs
        refreshTimer.restart()
    }

    fun refreshNow() {
        if (disposed) return
        refreshTimer.stop()
        val key = selectedKey
        ReadAction.nonBlocking<PreviewPage> { renderPreview(key) }
            .expireWith(this)
            .coalesceBy(this)
            .finishOnUiThread(ModalityState.any()) { page ->
                when (page) {
                    is PreviewPage.Message -> {
                        showMessage(page.title, page.html)
                    }

                    is PreviewPage.Diagram -> {
                        updateViewSelector(page.rendered.views, page.rendered.selectedKey)
                        show(diagramHtml(page.rendered.svg, page.source))
                    }
                }
            }
            .submit(AppExecutorUtil.getAppExecutorService())
    }

    private fun renderPreview(viewKey: String?): PreviewPage = when (val input = source()) {
        null -> PreviewPage.Message("Structurizr Preview", "Open a <code>.dsl</code> file to see its diagrams.")
        is PreviewSource.Unavailable -> PreviewPage.Message("Structurizr Preview", input.message)
        is PreviewSource.Workspace -> {
            val rendered = DiagramRendererService.getInstance(project).render(input, viewKey)
            if (rendered != null) PreviewPage.Diagram(rendered, input)
            else PreviewPage.Message("Preview Error", "The diagram could not be rendered. See the IDE log for details.")
        }
    }

    private fun updateViewSelector(
        views: List<ViewOption>,
        viewKey: String?,
    ) {
        updatingSelector = true
        try {
            if (viewModel.size != views.size || views.indices.any { viewModel.getElementAt(it) != views[it] }) {
                viewModel.removeAllElements()
                views.forEach { viewModel.addElement(it) }
            }
            val selected = views.firstOrNull { it.key == viewKey }
            viewModel.selectedItem = selected
            viewComboBox.isEnabled = views.isNotEmpty()
            selectedView = selected?.label
        } finally {
            updatingSelector = false
        }
    }

    private fun show(html: String) {
        pagesShown++
        lastPage = html
        if (browser != null) pages.show(html)
    }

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

    private fun diagramHtml(body: String, input: PreviewSource.Workspace): String {
        val bg = colorHex(UIUtil.getPanelBackground())
        val fg = colorHex(UIUtil.getLabelForeground())
        val note = input.editedFragment?.let { edited ->
            fun name(file: VirtualFile) = StringUtil.escapeXmlEntities(file.pathInProject(project))
            """<div class="note">Diagrams of the workspace <code>${name(input.file)}</code>, which includes <code>${name(edited)}</code></div>"""
        }.orEmpty()
        return """<!DOCTYPE html><html><head><meta charset="UTF-8"><style>
            html,body{margin:0;padding:0;background:$bg}
            .note{font:12px -apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;color:$fg;text-align:center;padding:8px 12px 0}
            .note code{padding:1px 5px;border-radius:4px;background:rgba(127,127,127,.2)}
            .wrap{padding:12px}
            .card{background:#fff;border-radius:8px;box-shadow:0 2px 10px rgba(0,0,0,.25);overflow:hidden;line-height:0;
                  width:fit-content;max-width:100%;margin:0 auto}
            svg{display:block;max-width:100%;height:auto}
            </style></head><body>$note<div class="wrap"><div class="card">$body</div></div></body></html>"""
    }

    private fun showMessage(title: String, html: String) {
        updateViewSelector(emptyList(), null)
        val bg = colorHex(UIUtil.getPanelBackground())
        val fg = colorHex(UIUtil.getLabelForeground())
        show(
            """<!DOCTYPE html><html><head><meta charset="UTF-8"><style>
            body{font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;display:flex;justify-content:center;
                 align-items:center;height:100vh;margin:0;background:$bg;color:$fg}
            .box{text-align:center;padding:${JBUI.scale(32)}px} h3{margin-bottom:12px}
            code{padding:1px 6px;border-radius:4px;background:rgba(127,127,127,.2)}
            </style></head><body><div class="box"><h3>$title</h3><p>$html</p></div></body></html>"""
        )
    }

    private fun colorHex(color: Color): String = "#%02x%02x%02x".format(Locale.ROOT, color.red, color.green, color.blue)

    override fun dispose() {
        disposed = true
        refreshTimer.stop()
        browser = null
    }

    private sealed interface PreviewPage {
        data class Message(val title: String, val html: String) : PreviewPage
        data class Diagram(val rendered: PreviewResult, val source: PreviewSource.Workspace) : PreviewPage
    }

    companion object {
        private const val TOOLBAR_PLACE = "StructurizrPreviewToolbar"

        @JvmField
        val REFRESH_TOPIC: Topic<Runnable> = Topic.create("Structurizr preview refresh", Runnable::class.java)

        fun refreshAll(project: Project) {
            ApplicationManager.getApplication().invokeLater({
                if (!project.isDisposed) project.messageBus.syncPublisher(REFRESH_TOPIC).run()
            }, ModalityState.any())
        }
    }
}
