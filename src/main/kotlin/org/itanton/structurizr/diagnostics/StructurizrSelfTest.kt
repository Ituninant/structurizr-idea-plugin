package org.itanton.structurizr.diagnostics

import com.intellij.codeInsight.lookup.LookupElementPresentation
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.codeInsight.TargetElementUtil
import com.intellij.icons.AllIcons
import com.intellij.ide.DataManager
import com.intellij.ide.impl.ProjectUtil
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ApplicationStarter
import com.intellij.openapi.application.ex.ApplicationEx
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.actionSystem.TypedAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.impl.DocumentMarkupModel
import com.intellij.openapi.fileEditor.ex.FileEditorProviderManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Ref
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiSearchHelper
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.search.UsageSearchContext
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.PsiUtilBase
import com.intellij.refactoring.rename.RenameProcessor
import com.intellij.refactoring.rename.RenamePsiElementProcessor
import com.intellij.refactoring.rename.RenameUtil
import com.intellij.usageView.UsageInfo
import com.intellij.util.containers.MultiMap
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.Icon
import kotlin.system.exitProcess
import com.intellij.codeInsight.daemon.impl.HighlightInfo
import org.itanton.structurizr.files.pathInProject
import org.itanton.structurizr.index.StructurizrWorkspaceIndex
import org.itanton.structurizr.language.StructurizrFile
import org.itanton.structurizr.language.StructurizrFileType
import org.itanton.structurizr.language.StructurizrIcons
import org.itanton.structurizr.language.StructurizrIdentifierAssignment
import org.itanton.structurizr.language.StructurizrKeywordStatement
import org.itanton.structurizr.language.StructurizrRelationship
import org.itanton.structurizr.language.StructurizrTokenTypes
import org.itanton.structurizr.language.StructurizrWordLeaf
import org.itanton.structurizr.navigation.StructurizrElementReference
import org.itanton.structurizr.navigation.StructurizrPathReference
import org.itanton.structurizr.navigation.StructurizrPathReferences
import org.itanton.structurizr.navigation.StructurizrReferences
import org.itanton.structurizr.preview.DiagramRendererService
import org.itanton.structurizr.preview.PreviewSource
import org.itanton.structurizr.preview.StructurizrPreviewContent
import org.itanton.structurizr.validation.StructurizrFileValidation

private const val MODEL_FRAGMENT = "frag-model.dsl"

class StructurizrSelfTestStarter : ApplicationStarter {
    override val isHeadless: Boolean get() = true

    override val requiredModality: Int get() = ApplicationStarter.NOT_IN_EDT

    override fun main(args: List<String>) {
        val application = ApplicationManager.getApplication()
        check(application.isHeadlessEnvironment) { "start the IDE with -Djava.awt.headless=true: the command has no window" }
        val projectDirectory = Path.of(args[1])
        val report = File(args[2])
        val project = ProjectUtil.openOrImport(projectDirectory) ?: error("cannot open $projectDirectory")
        val done = CountDownLatch(1)
        application.invokeAndWait({
            DumbService.getInstance(project).runWhenSmart {
                application.executeOnPooledThread {
                    try {
                        SelfTest(project, report).run()
                    } finally {
                        done.countDown()
                    }
                }
            }
        }, ModalityState.nonModal())
        done.await(1, TimeUnit.MINUTES)
        application.invokeAndWait({ if (!project.isDisposed) ProjectManager.getInstance().closeAndDispose(project) }, ModalityState.nonModal())
        exitIde(application)
        exitProcess(0)
    }

    companion object {
        private fun exitIde(application: Application) {
            application.invokeAndWait({ (application as ApplicationEx).exit(false, true) }, ModalityState.nonModal())
        }
    }
}

private class SelfTest(private val project: Project, private val report: File) {
    private val log = Logger.getInstance(StructurizrSelfTestStarter::class.java)
    private val application = ApplicationManager.getApplication()
    private val lines = ArrayList<String>()
    private val editors = HashMap<String, Editor>()

    private var samples: VirtualFile? = null

    fun run() {
        try {
            samples = edt {
                ProjectRootManager.getInstance(project).contentRoots.firstOrNull()?.let { VfsUtil.findRelativeFile("zz-samples", it) }
            }
        } catch (e: Throwable) {
            record("samples", "FAIL", "crashed: $e")
        }
        if (samples != null) {
            check("enter-indents") { enterIndent() }
            check("completion") { completion() }
            check("highlighting-after-edits") { highlightingAfterEdits() }
            check("completion-icons") { completionIcons() }
            check("validation-underlines") { validationUnderlines() }
            check("validation-in-editor") { validationInEditor() }
            check("go-to-declaration") { goToDeclaration() }
            check("hierarchical-identifiers") { hierarchicalIdentifiers() }
            check("go-to-path") { goToPath() }
            check("go-to-path-in-workspaces") { goToPathInWorkspaces() }
            check("find-usages") { findUsages() }
            check("rename-back-in-workspaces") { renameBackInWorkspaces() }
            check("rename-directory-back-in-workspaces") { renameDirectoryBackInWorkspaces() }
            check("preview-in-tool-window") { previewInToolWindow() }
            check("preview-renders-workspaces") { previewRendersWorkspaces() }
            check("preview-renders-fragments") { previewRendersFragments() }
            check("validation-matches-preview") { validationMatchesPreview() }
            check("rename") { rename() }
            check("rename-included-file") { renameIncludedFile() }
        }
        edt { editors.values.forEach { EditorFactory.getInstance().releaseEditor(it) } }
        record("summary", "done", "passed=${count(" ok ")} skipped=${count(" skipped ")} failed=${count(" FAIL ")}")
    }

    private fun check(name: String, body: () -> Unit) {
        val written = synchronized(lines) { lines.size }
        try {
            body()
        } catch (e: Throwable) {
            log.error("Structurizr self-test: $name crashed", e)
            record(name, "FAIL", "crashed: $e")
        }
        if (synchronized(lines) { lines.size } == written) record(name, "FAIL", "the check recorded nothing")
    }

    private fun count(outcome: String): Int = synchronized(lines) { lines.count { outcome in it } }

    private fun <T> edt(task: () -> T): T {
        var result: T? = null
        application.invokeAndWait({ result = task() }, ModalityState.nonModal())
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun record(check: String, outcome: String, details: String) {
        synchronized(lines) {
            lines += "SELFTEST $check $outcome $details"
            report.writeText(lines.joinToString("\n", postfix = "\n"))
        }
    }

    private fun editor(name: String): Editor = edt {
        editors.getOrPut(name) {
            val file = samples?.findChild(name) ?: error("no $name in the samples")
            val psi = PsiManager.getInstance(project).findFile(file) ?: error("$name is not a file the plugin reads")
            val document = PsiDocumentManager.getInstance(project).getDocument(psi) ?: error("$name has no document")
            EditorFactory.getInstance().createEditor(document, project, file.fileType, false)
        }
    }

    private fun text(editor: Editor): String = edt { editor.document.text }

    private fun caret(editor: Editor): Int = edt { editor.caretModel.offset }

    private fun caret(editor: Editor, offset: Int) = edt { editor.caretModel.moveToOffset(offset) }

    private fun type(editor: Editor, text: String) {
        edt {
            val action = TypedAction.getInstance()
            val context = contextOf(editor)
            for (c in text) action.actionPerformed(editor, c, context)
        }
        commit(editor)
    }

    private fun invoke(editor: Editor, id: String) {
        edt {
            val action = ActionManager.getInstance().getAction(id) ?: error("no action $id")
            val context = SimpleDataContext.builder().add(CommonDataKeys.EDITOR, editor).setParent(contextOf(editor)).build()
            val event = AnActionEvent.createEvent(context, Presentation(), "StructurizrSelfTest", ActionUiKind.NONE, null)
            ActionUtil.performAction(action, event)
        }
        commit(editor)
    }

    private fun commit(editor: Editor) = edt { PsiDocumentManager.getInstance(project).commitDocument(editor.document) }

    private fun contextOf(editor: Editor): DataContext =
        SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).setParent(DataManager.getInstance().getDataContext(editor.component)).build()

    private fun <T : Any> awaitPreview(probe: () -> T?): T? {
        val deadline = System.currentTimeMillis() + 5000L
        while (true) {
            val value = edt(probe)
            if (value != null) return value
            if (System.currentTimeMillis() >= deadline) return null
            Thread.sleep(150)
        }
    }

    private fun lookup(editor: Editor, timeoutMs: Long): List<String>? {
        val deadline = System.currentTimeMillis() + timeoutMs
        var seen: List<String>? = null
        while (true) {
            val items = edt { LookupManager.getActiveLookup(editor)?.items?.map { it.lookupString } }
            if (items != null) {
                if (items.isNotEmpty()) return items
                seen = items
            }
            if (System.currentTimeMillis() >= deadline) return seen
            Thread.sleep(150)
        }
    }

    private fun completion(editor: Editor): List<String>? {
        if (edt { LookupManager.getActiveLookup(editor) } == null) invoke(editor, "CodeCompletion")
        return lookup(editor, 3000)
    }

    private fun choose(editor: Editor, text: String): String? {
        val before = text(editor)
        val chosen = edt {
            val lookup = LookupManager.getActiveLookup(editor)
            val item = lookup?.items?.firstOrNull { it.lookupString == text } ?: return@edt false
            lookup.currentItem = item
            true
        }
        if (!chosen) return null
        invoke(editor, "EditorChooseLookupItem")
        val deadline = System.currentTimeMillis() + 3000
        while (text(editor) == before && System.currentTimeMillis() < deadline) Thread.sleep(100)
        return lineToCaret(editor)
    }

    private fun lineToCaret(editor: Editor): String = edt {
        val document = editor.document
        val caret = editor.caretModel.offset
        document.getText(TextRange(document.getLineStartOffset(document.getLineNumber(caret)), caret))
    }

    private fun newLineInDynamicView(editor: Editor) {
        val text = text(editor)
        caret(editor, text.indexOf('\n', text.indexOf("\"flow\" {")))
        invoke(editor, "EditorEnter")
    }

    private fun enterIndent() {
        val editor = editor("workspace.dsl")
        val opening = "\"flow\" {"
        val brace = text(editor).indexOf(opening) + opening.length
        val rest = text(editor).let { it.substring(brace, it.indexOf('\n', brace)) }
        caret(editor, brace)
        invoke(editor, "EditorEnter")
        val line = text(editor).let { it.substring(brace + 1, it.indexOf('\n', brace + 1)) }
        val inserted = if (line.endsWith(rest)) line.length - rest.length else -1
        record("enter-indents", if (inserted == 12) "ok" else "FAIL",
            "Enter after the `{` of a line indented by 8 put $inserted spaces in front of what stood right of the brace (12 expected); " +
                "the new line: \"$line\"")

        val typed = "\n        person \"P\" {}"
        val at = text(editor).indexOf("\n        !script init.groovy")
        edt { WriteCommandAction.runWriteCommandAction(project) { editor.document.insertString(at, typed) } }
        commit(editor)
        caret(editor, at + "\n        person \"P\" {".length)
        invoke(editor, "EditorEnter")
        val text = text(editor)
        val after = text.substring(at, text.indexOf('}', at) + 1)
        val expected = "\n        person \"P\" {\n" + " ".repeat(12) + "\n        }"
        record("enter-between-braces", if (after == expected) "ok" else "FAIL",
            "Enter between `{` and `}` on a line indented by 8 leaves ${after.replace("\n", "\\n")}; expected ${expected.replace("\n", "\\n")}")
    }

    private fun completion() {
        val editor = editor("workspace.dsl")
        newLineInDynamicView(editor)

        type(editor, "client ->")
        val before = lookup(editor, 600)
        type(editor, " ")
        val afterArrow = lookup(editor, 2500)
        record("autopopup-after-arrow",
            if (before == null && afterArrow != null && "api" in afterArrow && "client" !in afterArrow) "ok" else "FAIL",
            "lookup before the space after 'client ->': $before; after it: ${afterArrow?.size ?: 0} items, ${afterArrow?.take(5)}")

        type(editor, " ")
        Thread.sleep(600)
        val afterSpace = lineToCaret(editor)
        val closed = edt { LookupManager.getActiveLookup(editor) == null }
        record("space-after-arrow", if (afterSpace.endsWith("client ->  ") && closed) "ok" else "FAIL",
            "the line up to the caret after a second space following 'client ->': \"${afterSpace.trimStart()}\", lookup closed: $closed")

        newLineInDynamicView(editor)
        type(editor, "client ->")
        val last = text(editor).lastIndexOf("client ->") + "cl".length
        ReadAction.computeBlocking<Unit, RuntimeException> {
            val relationship = PsiDocumentManager.getInstance(project).getPsiFile(editor.document)?.findElementAt(last)?.parent
            (relationship as? StructurizrRelationship)?.let { it.source; it.destination }
        }
        type(editor, " ap")
        val afterHighlighting = lookup(editor, 2500)
        record("autopopup-after-highlighting",
            if (afterHighlighting != null && afterHighlighting.toList() == listOf("api")) "ok" else "FAIL",
            "lookup after typing 'client -> ap' with the statement read after its arrow: $afterHighlighting")
        edt { LookupManager.getInstance(project).hideActiveLookup() }

        newLineInDynamicView(editor)
        type(editor, "client -> a")
        val automatic = lookup(editor, 2500)
        record("autopopup-while-typing", if (automatic != null && "api" in automatic) "ok" else "FAIL", "lookup after typing 'client -> a', by itself: $automatic")

        val items = completion(editor)
        val line = choose(editor, "api")
        record("completion-for-destination",
            if (items != null && "api" in items && "client" !in items && items.all { "a" in it.lowercase() } && line?.trim() == "client -> api") {
                "ok"
            } else {
                "FAIL"
            },
            "proposed for 'client -> a': $items; choosing 'api' leaves the line \"$line\"")
        edt { LookupManager.getInstance(project).hideActiveLookup() }

        val fragment = editor("frag-transitive.dsl")
        caret(fragment, text(fragment).length)
        invoke(fragment, "EditorEnter")
        type(fragment, "s")
        val keywords = completion(fragment)
        val keywordLine = choose(fragment, "softwareSystem")
        record("completion-for-keywords",
            if (keywords != null && "softwareSystem" in keywords && "systemContext" !in keywords && keywords.all { "s" in it.lowercase() } &&
                keywordLine?.trim() == "softwareSystem") {
                "ok"
            } else {
                "FAIL"
            },
            "proposed for 's' in a model fragment: $keywords; choosing 'softwareSystem' leaves the line \"$keywordLine\"")
    }

    private fun completionIcons() {
        val editor = editor("workspace.dsl")
        edt { LookupManager.getInstance(project).hideActiveLookup() }
        newLineInDynamicView(editor)
        type(editor, "client")
        type(editor, " ->")
        type(editor, " ")
        val items = lookup(editor, 2500).orEmpty()
        fun iconsOf(): Map<String, Icon?> = edt {
            LookupManager.getActiveLookup(editor)?.items?.associate { item ->
                val presentation = LookupElementPresentation()
                item.renderElement(presentation)
                item.lookupString to presentation.icon
            }
        }.orEmpty()
        val icons = iconsOf()
        edt { LookupManager.getInstance(project).hideActiveLookup() }
        val kinds = ReadAction.computeBlocking<Map<String, String>, RuntimeException> {
            StructurizrWorkspaceIndex.of(project).elementsVisibleFrom(psiFile("workspace.dsl") ?: error("no workspace.dsl")).associate { it.name to it.kind }
        }
        val byKind = items.groupBy { kinds[it] ?: "?" }.mapValues { (kind, names) -> names.size to (icons[names.first()] === StructurizrIcons.ofElementKind(kind)) }
        val kindsDescribed = byKind.entries.joinToString(", ") { (kind, counted) -> "$kind ×${counted.first}" + if (counted.second) "" else " (another icon)" }
        val wrong = items.count { icons[it] !== StructurizrIcons.ofElementKind(kinds[it] ?: "") }
        val firstLine = text(editor).indexOf('\n')
        caret(editor, firstLine)
        invoke(editor, "EditorEnter")
        completion(editor)
        val keywordIcons = iconsOf()
        edt { LookupManager.getInstance(project).hideActiveLookup() }
        invoke(editor, "EditorBackSpace")
        val kindIcons = listOf("person", "software-system", "container", "component", "deployment-node", "external-system")
        val brokenIcons = (kindIcons + kindIcons.map { "${it}_dark" }).filterNot(::isSvgIcon)
        val modelIcon = keywordIcons["model"] === StructurizrIcons.MODEL
        val viewsIcon = keywordIcons["views"] === StructurizrIcons.VIEWS
        val ideIcon = keywordIcons["!include"] === AllIcons.Nodes.Static
        val ok = items.size >= 5 && wrong == 0 && byKind.size >= 3 && byKind.values.all { it.second } && modelIcon && viewsIcon && ideIcon && brokenIcons.isEmpty()
        fun has(what: Boolean) = if (what) "has" else "has not"
        record("completion-icons", if (ok) "ok" else "FAIL",
            "icons of the kinds that are no SVG in the plugin: $brokenIcons; ${items.size} elements proposed after 'client -> ', with the icon of their kind: $kindsDescribed; " +
                "$wrong with another icon than the kind's; keywords in the body of the workspace: model " + has(modelIcon) +
                " the icon of a model, views " + has(viewsIcon) + " the icon of views, !include " + (if (ideIcon) "keeps" else "does not keep") +
                " the icon of the IDE")
    }

    private fun isSvgIcon(name: String): Boolean = runCatching {
        val stream = StructurizrIcons::class.java.getResourceAsStream("/icons/$name.svg") ?: return false
        stream.use {
            val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            factory.newDocumentBuilder().parse(it).documentElement.tagName.endsWith("svg")
        }
    }.getOrDefault(false)

    private fun validationUnderlines() {
        val editor = editor("workspace.dsl")
        val step = "            client -> api \"calls\""
        val at = text(editor).indexOf(step) + step.length
        val typed = "\n            client -> nobody \"asks\"\n            api -> web \"not declared\"\n            web -> api \"declared\"" +
            "\n            include user -> api\n            exclude client -> api"
        edt { WriteCommandAction.runWriteCommandAction(project) { editor.document.insertString(at, typed) } }
        commit(editor)
        try {
            val problems = ReadAction.computeBlocking<List<String>, RuntimeException> {
                errorsUnderlined(PsiDocumentManager.getInstance(project).getPsiFile(editor.document) ?: error("no PSI"), TextRange(at, at + typed.length))
            }
            val expected = listOf(
                "Element 'nobody' is not defined in the workspace [nobody]",
                "Relationship 'api -> web' is not declared in the model [api -> web]",
                "Relationship 'user -> api' is not declared in the model [user -> api]",
            )
            val model = ReadAction.computeBlocking<List<String>, RuntimeException> {
                errorsUnderlined(psiFile("frag-transitive.dsl") ?: error("no frag-transitive.dsl"))
            }
            record("validation-underlines", if (problems == expected && model.isEmpty()) "ok" else "FAIL",
                "in the dynamic view: ${problems.joinToString("; ")}; in the model fragment frag-transitive.dsl: ${model.joinToString("; ")} (nothing expected)")
        } finally {
            edt { WriteCommandAction.runWriteCommandAction(project) { editor.document.deleteString(at, at + typed.length) } }
            commit(editor)
        }
    }

    private fun errorsUnderlined(psi: PsiFile, range: TextRange? = null): List<String> {
        if (psi !is StructurizrFile) return emptyList()
        val validation = StructurizrFileValidation(psi)
        val source = psi.text
        return buildList {
            PsiTreeUtil.processElements(psi) { element ->
                validation.validate(element) { errorRange, message ->
                    if (range?.contains(errorRange.startOffset) != false) {
                        add("$message [${errorRange.substring(source)}]")
                    }
                }
                true
            }
        }
    }

    private fun validationInEditor() {
        val found = ReadAction.computeBlocking<Pair<VirtualFile, Pair<String, String>>?, RuntimeException> {
            val root = projectContentRoot()
            val outsideSamples = samples?.url ?: "\u0000"
            VfsUtil.collectChildrenRecursively(root).filter { !it.isDirectory && it.extension == "dsl" && !it.url.startsWith(outsideSamples) }
                .sortedBy { it.url }.asSequence().mapNotNull { PsiManager.getInstance(project).findFile(it) }.firstNotNullOfOrNull { psi ->
                    val view = PsiTreeUtil.collectElementsOfType(psi, StructurizrKeywordStatement::class.java)
                        .firstOrNull { statement -> statement.isKeyword("dynamic") && statement.block?.statements?.any { it is StructurizrRelationship && it.source != null && it.destination != null } == true }
                        ?: return@firstNotNullOfOrNull null
                    val step = view.block!!.statements.filterIsInstance<StructurizrRelationship>().first { it.source != null && it.destination != null }
                    if (dynamicHeader.containsMatchIn(psi.text)) psi.virtualFile to (step.source!!.text to step.destination!!.text) else null
                }
        }
        if (found == null) {
            record("validation-in-editor", "skipped", "no file of the project outside the samples has a dynamic view with a step")
            return
        }
        val (file, step) = found
        edt { FileEditorManager.getInstance(project).openFile(file, true) }
        val editor = edt { FileEditorManager.getInstance(project).selectedTextEditor ?: error("no editor for ${file.name}") }
        val document = editor.document

        fun errorsOn(line: Int): List<Pair<String, String>> = ReadAction.computeBlocking<List<Pair<String, String>>, RuntimeException> {
            val from = document.getLineStartOffset(line)
            val to = document.getLineEndOffset(line)
            DocumentMarkupModel.forDocument(document, project, false).allHighlighters.asSequence()
                .mapNotNull { it.errorStripeTooltip as? HighlightInfo }
                .filter { it.severity == HighlightSeverity.ERROR && it.endOffset > from && it.startOffset < to }
                .sortedBy { it.startOffset }
                .map { document.getText(TextRange(it.startOffset, it.endOffset)) to it.description.orEmpty() }.toList()
        }

        fun settledLines(first: Int, count: Int): List<List<Pair<String, String>>> {
            var last: List<List<Pair<String, String>>>? = null
            var stable = 0
            val deadline = System.currentTimeMillis() + 10000
            while (System.currentTimeMillis() < deadline) {
                val now = (first until first + count).map { errorsOn(it) }
                if (now == last) {
                    if (++stable >= 3) return now
                } else {
                    stable = 0
                }
                last = now
                Thread.sleep(300)
            }
            return last.orEmpty()
        }

        fun differences(lines: List<Pair<String, List<Pair<String, String>>>>, seen: List<List<Pair<String, String>>>): List<String> =
            lines.mapIndexedNotNull { i, (line, expected) ->
                val found = seen.getOrElse(i) { emptyList() }
                val matches = found.size == expected.size && expected.withIndex().all { (j, e) -> found[j].first == e.first && found[j].second.contains(e.second) }
                if (matches) null else "'${line.trim()}' is underlined ${found.joinToString(prefix = "[", postfix = "]") { "'${it.first}' (${it.second.take(40)})" }}"
            }

        val notDefined = "is not defined"
        val noKeyword = "neither a keyword"
        val pasted = listOf(
            "    keycloakbl -> userGrades" to listOf("keycloakbl" to notDefined, "userGrades" to notDefined),
            "    keycloakбl -> userGrades" to listOf("keycloakбl" to "another alphabet", "userGrades" to notDefined),
            "    -> userGrades" to listOf("->" to "starts with the element", "userGrades" to notDefined),
            "    \"keycloakbl\" -> userGrades" to listOf("\"keycloakbl\"" to "Unexpected"),
            "    ${step.first} -> ${step.second}" to emptyList(),
            "    еуые" to listOf("еуые" to noKeyword),
            "    dddd -> sasdasd" to listOf("dddd" to notDefined, "sasdasd" to notDefined),
            "    asdasda" to listOf("asdasda" to noKeyword),
            "    ${step.first}" to emptyList(),
            "    ${step.first} foo" to listOf(step.first to noKeyword),
        )
        val wrong = ArrayList<String>()
        val original = edt { document.text }
        try {
            val at = beforeTheClosingLine(document)
            edt { WriteCommandAction.runWriteCommandAction(project) { document.insertString(at, pasted.joinToString("\n", postfix = "\n") { it.first }) } }
            commit(editor)
            wrong += differences(pasted, settledLines(edt { document.getLineNumber(at) }, pasted.size))

            var typed = beforeTheClosingLine(document)
            caret(editor, typed)
            type(editor, "    ${step.first}")
            wrong += differences(listOf("${step.first}, alone" to emptyList()), settledLines(edt { document.getLineNumber(typed) }, 1))
            type(editor, " -> ${step.second}\n")
            wrong += differences(listOf("${step.first} -> ${step.second}, typed" to emptyList()), settledLines(edt { document.getLineNumber(typed) }, 1))

            typed = beforeTheClosingLine(document)
            caret(editor, typed)
            type(editor, "    petrov -> sidorov\n")
            wrong += differences(listOf("petrov -> sidorov, typed" to listOf("petrov" to notDefined, "sidorov" to notDefined)), settledLines(edt { document.getLineNumber(typed) }, 1))
        } finally {
            edt { WriteCommandAction.runWriteCommandAction(project) { document.setText(original) } }
            commit(editor)
            edt { FileEditorManager.getInstance(project).closeFile(file) }
        }
        record("validation-in-editor", if (wrong.isEmpty()) "ok" else "FAIL",
            "in ${file.pathInProject(project)}, through the daemon of the IDE: ${pasted.size} lines written at once and 3 typed; " +
                (if (wrong.isNotEmpty()) wrong.joinToString("; ") else "each underlined as it should be, and an element of the workspace alone on a line not at all"))
    }

    private fun beforeTheClosingLine(document: Document): Int = edt {
        val header = dynamicHeader.find(document.text) ?: error("no dynamic view")
        val closing = closingBrace.find(document.text, header.range.last) ?: error("no end of the dynamic view")
        document.getLineStartOffset(document.getLineNumber(closing.range.first))
    }

    private fun validationMatchesPreview() {
        val root = projectContentRoot()
        val workspaces = projectWorkspaces(root)
        if (workspaces.isEmpty()) {
            record("validation-matches-preview", "skipped", "no directory of the project has a workspace.dsl")
            return
        }
        val (expected, files) = ReadAction.computeBlocking<Pair<Set<Pair<String, String>>, List<VirtualFile>>, RuntimeException> {
            val steps = HashSet<Pair<String, String>>()
            for (file in workspaces) {
                val workspace = DiagramRendererService.workspace(file)
                val declared = workspace.relationships.map { it.source to it.destination }.toSet()
                for (view in workspace.views) {
                    for (step in view.steps) {
                        val source = workspace.resolve(step.source) ?: continue
                        val destination = workspace.resolve(step.destination) ?: continue
                        if (source to destination !in declared) steps += step.source.lowercase() to step.destination.lowercase()
                    }
                }
            }
            steps to VfsUtil.collectChildrenRecursively(root).filter { !it.isDirectory && it.fileType == StructurizrFileType && "/${samples?.name}/" !in it.path }
        }
        val found = ReadAction.computeBlocking<List<String>, RuntimeException> {
            files.flatMap { file -> PsiManager.getInstance(project).findFile(file)?.let(::errorsUnderlined).orEmpty() }
        }
        val undeclared = found.filter { it.startsWith("Relationship '") }.map { it.substringAfter("'").substringBefore("' is not declared").lowercase() }
            .map { it.substringBefore(" -> ") to it.substringAfter(" -> ") }.toSet()
        val undefined = found.filter { it.startsWith("Element '") }
        val others = found.filterNot { it.startsWith("Element '") || it.startsWith("Relationship '") }
        record("validation-matches-preview", if (undefined.isEmpty() && undeclared == expected && others.isEmpty()) "ok" else "FAIL",
            "in ${files.size} files: elements defined nowhere ${undefined.size} ${undefined.take(5)}; steps of dynamic views with a relationship the model does not declare: " +
                "the annotator ${undeclared.size}, the reader of the preview ${expected.size}" +
                (if (undeclared == expected) "" else "; only the annotator: ${(undeclared - expected).take(8)}, only the reader: ${(expected - undeclared).take(8)}") +
                "; anything else underlined: ${others.size}, and each kind: " +
                others.groupingBy { it.substringBefore(" [") }.eachCount().entries.joinToString(", ") { "${it.value}× ${it.key.take(70)}" })
    }

    private fun highlightingAfterEdits() {
        val editor = editor("workspace.dsl")
        newLineInDynamicView(editor)
        type(editor, "client -> api \"uses it\"")

        val caret = caret(editor)
        fun read(): String = ReadAction.computeBlocking<String, RuntimeException> {
            val psi = PsiDocumentManager.getInstance(project).getPsiFile(editor.document) ?: error("no PSI")
            val relationship = psi.findElementAt(caret - 1)?.let { PsiTreeUtil.getParentOfType(it, StructurizrRelationship::class.java) }
                ?: error("no relationship around the caret")
            val parts = listOfNotNull(relationship.source, relationship.arrow, relationship.destination) + relationship.description
            relationship.textRange.toString() + ": " + parts.joinToString(" ") { part ->
                "\"${part.text}\"" + if (part.isValid && relationship.textRange.contains(part.textRange)) "" else "!"
            }
        }
        val before = read()
        repeat(3) { invoke(editor, "EditorBackSpace") }
        type(editor, "s it\" now")
        val after = read()
        edt { LookupManager.getInstance(project).hideActiveLookup() }
        record("highlighting-after-edits", if ("!" !in after && "\"now\"" in after) "ok" else "FAIL",
            "before: $before; after Backspace three times and typing 's it\" now': $after")
    }

    private fun previewInToolWindow() {
        val manager = FileEditorManager.getInstance(project)
        val samples = samples ?: error("no samples")
        val workspace = samples.findChild("workspace.dsl") ?: error("no workspace.dsl in the samples")
        val fragment = samples.findChild("frag-views.dsl") ?: error("no frag-views.dsl in the samples")
        val orphan = edt {
            WriteCommandAction.runWriteCommandAction(project, Computable {
                VfsUtil.copyFile(null, samples.findChild("frag-body.dsl") ?: error("no frag-body.dsl"), samples, "orphan-" + System.nanoTime() + ".dsl")
            })
        } ?: error("the copy was not made")
        val content = edt { StructurizrPreviewContent(project) }
        try {
            fun showing(file: VirtualFile): Pair<String, String?> {
                val before = edt { content.panel.pagesShown }
                edt { manager.openFile(file, true) }
                awaitPreview { content.panel.pagesShown.takeIf { it > before && content.trackedFile == file } }
                return edt { content.panel.lastPage }.orEmpty() to edt { content.panel.selectedView }
            }
            val (workspacePage, _) = showing(workspace)
            val (fragmentPage, fragmentView) = showing(fragment)
            val (orphanPage, _) = showing(orphan)
            val ours = FileEditorProviderManager.getInstance().getProviderList(project, workspace).filter { it.javaClass.name.startsWith("org.itanton") }
            val defined = ReadAction.computeBlocking<List<String>, RuntimeException> { DiagramRendererService.getInstance(project).viewsDefinedIn(fragment) }
            val viewOfFragment = defined.any { fragmentView?.contains(it) == true }
            val noted = "which includes <code>${fragment.pathInProject(project)}</code>" in fragmentPage
            record("preview-in-tool-window",
                if (ours.isEmpty() && content.trackedFile == orphan && "<svg" in workspacePage && "which includes" !in workspacePage &&
                    "<svg" in fragmentPage && noted && viewOfFragment && "<svg" !in orphanPage && "no workspace includes" in orphanPage) "ok" else "FAIL",
                "editors of ours that the IDE has for a .dsl file: ${ours.size}; the workspace: diagram " +
                    "${if ("<svg" in workspacePage) "shown" else "not shown"}; the fragment frag-views.dsl: diagram " +
                    "${if ("<svg" in fragmentPage) "shown" else "not shown"}, " +
                    "${if (noted) "a line says which workspace" else "no line says which workspace"}, the view \"$fragmentView\" " +
                    "${if (viewOfFragment) "is" else "is not"} one of its own, ${defined.joinToString()}; " +
                    "the file that no workspace includes: ${if ("<svg" in orphanPage) "a diagram is shown" else "no diagram"}, " +
                    (if ("no workspace includes" in orphanPage) "it says why" else "it does not say why"))
        } finally {
            edt {
                manager.closeFile(orphan)
                manager.closeFile(fragment)
                manager.closeFile(workspace)
                Disposer.dispose(content)
                WriteCommandAction.runWriteCommandAction(project) { orphan.delete(this@SelfTest) }
            }
        }
    }

    private fun previewRendersFragments() {
        val root = ProjectRootManager.getInstance(project).contentRoots.firstOrNull() ?: error("no content root")
        if (root.children.none { it.isDirectory && it.findChild("workspace.dsl") != null }) {
            record("preview-renders-fragments", "skipped", "no directory of the project has a workspace.dsl")
            return
        }
        val service = DiagramRendererService.getInstance(project)
        val (fragments, failed) = ReadAction.computeBlocking<Pair<Int, List<String>>, RuntimeException> {
            var count = 0
            val failed = ArrayList<String>()
            for (file in VfsUtil.collectChildrenRecursively(root)) {
                if (file.isDirectory || file.fileType != StructurizrFileType || "/${samples?.name}/" in file.path) continue
                val source = service.sourceOf(file) as? PreviewSource.Workspace ?: continue
                if (source.editedFragment == null) continue
                count++
                val result = service.render(source, null)
                if (result == null || "<svg" !in result.svg) failed += file.pathInProject(project)
            }
            count to failed
        }
        record("preview-renders-fragments", if (fragments > 0 && failed.isEmpty()) "ok" else "FAIL",
            "$fragments files of the project that a workspace includes are shown as the diagrams of that workspace" +
                if (failed.isEmpty()) "" else "; not shown: $failed")
    }

    private fun previewRendersWorkspaces() {
        val root = ProjectRootManager.getInstance(project).contentRoots.firstOrNull() ?: error("no content root")
        val workspaces = root.children.filter { it.isDirectory }.mapNotNull { it.findChild("workspace.dsl") }
        if (workspaces.isEmpty()) {
            record("preview-renders-workspaces", "skipped", "no directory of the project has a workspace.dsl")
            return
        }
        val rendered = workspaces.associate { file ->
            file.parent.name to ReadAction.computeBlocking<Pair<Boolean, Int>, RuntimeException> {
                val result = DiagramRendererService.getInstance(project).render(DiagramRendererService.currentText(file), null, file)
                Pair(result != null && "<svg" in result.svg, result?.views?.size ?: 0)
            }
        }
        val failed = rendered.filter { !it.value.first }
        record("preview-renders-workspaces", if (failed.isEmpty()) "ok" else "FAIL",
            "${rendered.size} workspaces rendered with their `!include`s: " +
                rendered.entries.joinToString(", ") { "${it.key} (${it.value.second} views${if (!it.value.first) ", no diagram" else ""})" })
    }

    private class RenameFromDialog(project: Project, private val element: PsiElement, val to: String) : RenameProcessor(
        project, element, to, GlobalSearchScope.projectScope(project),
        element is PsiFile || element is PsiDirectory, element is PsiFile || element is PsiDirectory,
    ) {
        val notes = ArrayList<String>()

        var usages = -1
            private set

        override fun findUsages(): Array<out UsageInfo> = super.findUsages().also { usages = it.size }

        override fun isPreviewUsages(usages: Array<out UsageInfo>): Boolean {
            if (super.isPreviewUsages(usages)) notes += "the IDE would list the ${usages.size} usages and wait for \"Do Refactor\""
            return false
        }

        override fun preprocessUsages(refUsages: Ref<Array<out UsageInfo>>): Boolean {
            val conflicts = MultiMap<PsiElement, String>()
            RenameUtil.addConflictDescriptions(refUsages.get(), conflicts)
            RenamePsiElementProcessor.forElement(element).findExistingNameConflicts(element, to, conflicts)
            if (!conflicts.isEmpty) {
                notes += "the IDE would report conflicts: " + conflicts.keySet().flatMap { conflicts.get(it) }
                return false
            }
            return super.preprocessUsages(refUsages)
        }
    }

    private val allAccepted: Int get() = TargetElementUtil.REFERENCED_ELEMENT_ACCEPTED or TargetElementUtil.ELEMENT_NAME_ACCEPTED

    private fun renameFromDialog(element: PsiElement, to: String): Pair<String?, RenameFromDialog> {
        val rename = edt { RenameFromDialog(project, element, to) }
        val thrown = try {
            edt { rename.run() }
            edt { PsiDocumentManager.getInstance(project).commitAllDocuments() }
            null
        } catch (e: Throwable) {
            e.toString()
        }
        return thrown to rename
    }

    private fun RenameFromDialog.account(thrown: String?): String =
        "($usages usages${if (notes.isEmpty()) "" else "; " + notes.joinToString("; ")}${thrown?.let { "; it threw $it" } ?: ""})"

    private fun occurrences(name: String, texts: Map<String, String>): String {
        val word = Regex("(?<![A-Za-z0-9_])$name(?![A-Za-z0-9_])")
        val perFile = texts.mapValues { word.findAll(it.value).count() }.filterValues { it > 0 }
        return "${perFile.values.sum()} in ${perFile.size} files"
    }

    private fun renameForthAndBack(editor: Editor, temporaryName: String, texts: () -> Map<String, String>): Pair<String, String> {
        val before = texts()
        val fileName = ReadAction.computeBlocking<String?, RuntimeException> { PsiUtilBase.getPsiFileInEditor(editor, project)?.virtualFile?.name }
        fun atCaret(): PsiElement? = edt { TargetElementUtil.getInstance().findTargetElement(editor, allAccepted, editor.caretModel.offset) }

        val start = caret(editor)
        val word = ReadAction.computeBlocking<PsiElement?, RuntimeException> {
            PsiUtilBase.getPsiFileInEditor(editor, project)?.findElementAt(start)?.takeIf { it is StructurizrWordLeaf }
        } ?: return "FAIL" to "the caret is not on a word in $fileName (offset $start)"
        val name = ReadAction.computeBlocking<String, RuntimeException> { word.text }
        val wordStart = ReadAction.computeBlocking<Int, RuntimeException> { word.textRange.startOffset }
        val caretInside = start < wordStart + name.length
        val definition = atCaret() as? StructurizrIdentifierAssignment
            ?: return "FAIL" to "the IDE finds nothing to rename at '$name' in $fileName (it finds ${atCaret()?.javaClass?.simpleName}); the caret is ${if (caretInside) "in" else "not in"} the word"
        var happened = "the caret on '$name' in $fileName, ${occurrences(name, before)}: the IDE renames the definition"

        val (thrown, forth) = renameFromDialog(definition, temporaryName)
        happened += " to '$temporaryName' ${forth.account(thrown)}"
        val where = when (val caretNow = caret(editor)) {
            wordStart + temporaryName.length -> "right behind the renamed word"
            in wordStart until wordStart + temporaryName.length -> "in the renamed word"
            else -> "at offset $caretNow, away from the renamed word (${wordStart}..${wordStart + temporaryName.length})"
        }
        val again = atCaret() as? StructurizrIdentifierAssignment
        happened += "; the caret is $where, where the IDE finds " + (again?.let { "the definition again" } ?: "nothing to rename")
        val (thrownBack, back) = again?.let { renameFromDialog(it, name) } ?: (null to forth)
        if (again != null) {
            happened += "; back to '$name' ${back.account(thrownBack)}"
        }
        val after = texts()
        val files = (before.keys + after.keys).filter { before[it] != after[it] }
        happened += "; afterwards ${if (after == before) "every file reads as before" else "${files.size} files differ: ${files.take(4)}"}"
        happened += "; '$temporaryName': ${occurrences(temporaryName, after)}, '$name': ${occurrences(name, after)}"
        val ok = thrown == null && thrownBack == null && again != null && forth.usages > 0 && back.usages > 0 && after == before
        return (if (ok) "ok" else "FAIL") to happened
    }

    private fun dslTexts(root: VirtualFile, excluding: VirtualFile?): Map<String, String> = ReadAction.computeBlocking<Map<String, String>, RuntimeException> {
        VfsUtil.collectChildrenRecursively(root).filter { !it.isDirectory && it.extension == "dsl" && !it.url.startsWith(excluding?.url ?: "\u0000") }
            .associate { f -> f.pathInProject(project) to (FileDocumentManager.getInstance().getDocument(f)?.text ?: VfsUtilCore.loadText(f)) }
    }

    private fun renameBackInWorkspaces() {
        val root = edt { ProjectRootManager.getInstance(project).contentRoots.firstOrNull() } ?: error("no content root")
        val found = ReadAction.computeBlocking<Triple<String, Int, String>?, RuntimeException> {
            VfsUtil.collectChildrenRecursively(root).filter { !it.isDirectory && it.extension == "dsl" && !it.url.startsWith(samples?.url ?: "\u0000") }
                .sortedBy { it.url }.asSequence().mapNotNull { f -> PsiManager.getInstance(project).findFile(f) }.firstNotNullOfOrNull { psi ->
                    PsiTreeUtil.collectElements(psi) { it is StructurizrWordLeaf && StructurizrReferences.roleOf(it) != null }
                        .firstOrNull { word ->
                            (word.references.firstOrNull { it is StructurizrElementReference }?.resolve() as? StructurizrIdentifierAssignment)
                                ?.containingFile?.let { it != psi } == true
                        }?.let { Triple(psi.virtualFile.pathInProject(project), it.textRange.startOffset, it.text) }
                }
        }
        if (found == null) {
            record("rename-back-in-workspaces", "skipped", "no file of the project outside the samples refers to an element defined in another file")
            return
        }
        val (path, offset, name) = found
        val virtual = root.findFileByRelativePath(path) ?: error("no $path")
        val psi = edt { PsiManager.getInstance(project).findFile(virtual) ?: error("$path is not a file the plugin reads") }
        val editor = edt {
            EditorFactory.getInstance().createEditor(PsiDocumentManager.getInstance(project).getDocument(psi) ?: error("$path has no document"), project, virtual.fileType, false)
        }
        try {
            caret(editor, offset + name.length / 2)
            val (outcome, details) = renameForthAndBack(editor, name + "SelfTest") { dslTexts(root, samples) }
            record("rename-back-in-workspaces", outcome, details)
        } finally {
            edt { EditorFactory.getInstance().releaseEditor(editor) }
        }
    }

    private fun renameDirectoryBackInWorkspaces() {
        val root = edt { ProjectRootManager.getInstance(project).contentRoots.firstOrNull() } ?: error("no content root")
        val texts = { dslTexts(root, samples) }
        val outsideSamples = samples?.url ?: "\u0000"
        fun directoriesThroughPaths(): List<Pair<PsiDirectory, Int>> = ReadAction.computeBlocking<List<Pair<PsiDirectory, Int>>, RuntimeException> {
            VfsUtil.collectChildrenRecursively(root).filter { !it.isDirectory && it.extension == "dsl" && !it.url.startsWith(outsideSamples) }
                .sortedBy { it.url }.asSequence().mapNotNull { PsiManager.getInstance(project).findFile(it) }
                .flatMap { psi -> PsiTreeUtil.collectElementsOfType(psi, StructurizrKeywordStatement::class.java).asSequence() }
                .flatMap { statement -> statement.arguments.asSequence() }
                .flatMap { path -> StructurizrPathReferences.directorySteps(path).map { StructurizrPathReference(path, it, it) } }
                .mapNotNull { it.resolve() as? PsiDirectory }.filter { it.virtualFile != root }.distinct()
                .map { it to ReferencesSearch.search(it).findAll().size }.toList()
        }
        val found = ReadAction.computeBlocking<Pair<PsiDirectory, Int>?, RuntimeException> {
            val written = texts().values.joinToString("\n")
            val word = Regex("(?<![A-Za-z0-9_])[A-Za-z0-9_.-]+(?![A-Za-z0-9_])")
            directoriesThroughPaths().firstOrNull { (candidate, _) -> word.findAll(written).count { it.value == candidate.name } == ReferencesSearch.search(candidate).findAll().size }
        }
        if (found == null) {
            record("rename-directory-back-in-workspaces", "skipped", "no directory outside the samples is named by a step of a path, and by nothing else")
            return
        }
        val (directory, usagesFound) = found
        val name = ReadAction.computeBlocking<String, RuntimeException> { directory.name }
        val temporary = "$name-selftest"
        val before = texts()
        val (thrown, forth) = renameFromDialog(directory, temporary)
        val renamedNow = ReadAction.computeBlocking<Boolean, RuntimeException> { directory.isValid && directory.name == temporary }
        val (thrownBack, back) = if (renamedNow) renameFromDialog(directory, name) else null to forth
        val after = texts()
        val namedAsBefore = ReadAction.computeBlocking<Boolean, RuntimeException> { directory.isValid && directory.name == name }
        val moved = before.keys.filter { it !in after }.size
        val stepsOnly = ReadAction.computeBlocking<Boolean, RuntimeException> {
            ReferencesSearch.search(directory).findAll().all { it.canonicalText.endsWith("/") }
        }
        val ok = thrown == null && thrownBack == null && renamedNow && namedAsBefore && forth.usages > 0 && back.usages == forth.usages && after == before && stepsOnly
        record("rename-directory-back-in-workspaces", if (ok) "ok" else "FAIL",
            "the directory $name: the IDE finds $usagesFound references to it in paths${if (stepsOnly) ", each a step that ends in '/'" else ", not all of them steps"}; " +
                "renamed to $temporary ${forth.account(thrown)}" +
                (if (renamedNow) ", and back ${back.account(thrownBack)}" else ", which did not happen") +
                "; it is named as before: $namedAsBefore; ${if (after == before) "every file is where and as it was" else "${after.keys.count { it !in before }} files appeared and $moved are gone"}")
    }

    private val dynamicHeader = Regex("(?m)^\\s*dynamic\\s")
    private val closingBrace = Regex("(?m)^\\s*}\\s*$")

    private fun goToDeclaration() {
        val fragment = editor(MODEL_FRAGMENT)
        val use = text(fragment).indexOf("client -> user") + "cl".length
        caret(fragment, use)
        val (ok, described) = ReadAction.computeBlocking<Pair<Boolean, String>, RuntimeException> {
            val target = PsiDocumentManager.getInstance(project).getPsiFile(fragment.document)?.findElementAt(use)?.references?.firstOrNull()?.resolve()
            val found = target is StructurizrIdentifierAssignment && target.name == "client" &&
                target.containingFile?.virtualFile?.name == "workspace.dsl"
            found to (target?.let { "${it.containingFile?.virtualFile?.name}: ${it.text.take(60)}" } ?: "nothing")
        }
        record("go-to-declaration", if (ok) "ok" else "FAIL", "the reference 'client' of 'client -> user' in $MODEL_FRAGMENT resolves to $described")
    }

    private fun hierarchicalIdentifiers() {
        val workspace = editor("hierarchical-workspace.dsl")
        val fragment = editor("hierarchical-billing.dsl")
        val original = text(workspace)
        val originalFragment = text(fragment)

        fun targetAt(token: String, segmentOffset: Int): StructurizrIdentifierAssignment = edt {
            val offset = workspace.document.text.lastIndexOf(token)
            check(offset >= 0) { "Missing reference $token" }
            TargetElementUtil.getInstance().findTargetElement(workspace, allAccepted, offset + segmentOffset)
                as? StructurizrIdentifierAssignment ?: error("No target for $token at $segmentOffset")
        }

        fun replace(editor: Editor, value: String) {
            edt { WriteCommandAction.runWriteCommandAction(project) { editor.document.setText(value) } }
            commit(editor)
        }

        try {
            val leaf = targetAt("billing.api", "billing.a".length)
            val owner = targetAt("billing.api", 1)
            val orders = targetAt("orders.api", "orders.a".length)
            check(leaf.containingFile.name == "hierarchical-billing.dsl" && leaf != orders && owner.name == "billing")

            val (leafError, leafRename) = renameFromDialog(leaf, "gateway")
            check(leafError == null && leafRename.usages == 2 && text(workspace) == original.replace("billing.api", "billing.gateway")) {
                "Leaf rename ${leafRename.account(leafError)}"
            }
            check(text(fragment) == originalFragment.replace("api =", "gateway ="))

            val (ownerError, ownerRename) = renameFromDialog(targetAt("billing.gateway", 1), "payments")
            val renamed = original.replace("billing =", "payments =").replace("billing.api", "payments.gateway")
            check(ownerError == null && ownerRename.usages == 2 && text(workspace) == renamed) {
                "Owner rename ${ownerRename.account(ownerError)}"
            }

            replace(workspace, renamed.replace("-> orders.api", "-> orders."))
            caret(workspace, text(workspace).lastIndexOf("-> orders.") + "-> orders.".length)
            val items = completion(workspace)
            val inserted = choose(workspace, "orders.api")
            check(items?.containsAll(listOf("orders.api", "orders.adapter")) == true && inserted?.trim() == "payments.gateway -> orders.api") {
                "Qualified completion offered $items and inserted $inserted; the line reads ${lineToCaret(workspace)}"
            }
            record("hierarchical-identifiers", "ok", "navigated to both API declarations, renamed the owner and the leaf separately, and inserted orders.api")
        } finally {
            edt { LookupManager.getInstance(project).hideActiveLookup() }
            replace(workspace, original)
            replace(fragment, originalFragment)
        }
    }

    private fun psiFile(name: String): PsiFile? = ReadAction.computeBlocking<PsiFile?, RuntimeException> {
        samples?.findChild(name)?.let { PsiManager.getInstance(project).findFile(it) }
    }

    private fun goToPath() {
        val editor = editor("workspace.dsl")
        val original = text(editor)
        val typed = "\n!include ./frag-body.dsl\n!include \"frag-custom.dsl\"\n!include no-such-file.dsl" +
            "\ntheme ./frag-views.dsl\n!docs .\nicon \"data:image/svg+xml;utf8,<svg/>\"\ntheme https://example.com/theme.json"
        edt { WriteCommandAction.runWriteCommandAction(project) { editor.document.insertString(original.length, typed) } }
        commit(editor)
        try {
            fun followedFrom(offset: Int): String = ReadAction.computeBlocking<String, RuntimeException> {
                val reference = TargetElementUtil.findReference(editor, offset) ?: return@computeBlocking "nothing"
                reference.canonicalText + " -> " + named(reference.resolve())
            }
            val text = text(editor)
            val existing = text.indexOf("!include frag-views.dsl")
            val keyword = followedFrom(existing + "!inc".length)
            val path = followedFrom(existing + "!include frag-vie".length)
            val through = text.indexOf("!include ./frag-body.dsl")
            val directory = followedFrom(through + "!include .".length)
            val file = followedFrom(through + "!include ./frag-bo".length)
            val quoted = followedFrom(text.indexOf("!include \"frag-custom.dsl\"") + "!include \"frag-cu".length)
            val missing = followedFrom(text.indexOf("!include no-such-file.dsl") + "!include no-su".length)
            val theme = followedFrom(text.indexOf("theme ./frag-views.dsl") + "theme ./fra".length)
            val docs = followedFrom(text.indexOf("!docs .") + "!docs ".length)
            val dataUri = followedFrom(text.indexOf("icon \"data:") + "icon \"da".length)
            val url = followedFrom(text.indexOf("theme https") + "theme http".length)
            val onThePath = ReadAction.computeBlocking<String, RuntimeException> {
                val leaf = PsiDocumentManager.getInstance(project).getPsiFile(editor.document)?.findElementAt(through + "!include ./".length)
                    ?: return@computeBlocking "no leaf"
                leaf.references.joinToString(prefix = "[", postfix = "]") { it.canonicalText + " -> " + named(it.resolve()) }
            }
            val expectedFile = "./frag-body.dsl -> file frag-body.dsl"
            record("go-to-path",
                if (keyword == "nothing" && path == "frag-views.dsl -> file frag-views.dsl" && directory == expectedFile && file == expectedFile &&
                    quoted == "frag-custom.dsl -> file frag-custom.dsl" && missing == "no-such-file.dsl -> nothing" && theme == "./frag-views.dsl -> file frag-views.dsl" &&
                    docs == ". -> directory ${samples?.name}" && dataUri == "nothing" && url == "nothing" && onThePath == "[$expectedFile]") {
                    "ok"
                } else {
                    "FAIL"
                },
                "on '!include': $keyword; on 'frag-views.dsl': $path; on './' of './frag-body.dsl': $directory; on its file name: $file; " +
                    "on the quoted \"frag-custom.dsl\": $quoted; on 'no-such-file.dsl': $missing; on the path of theme: $theme; on the '.' of !docs: $docs; " +
                    "on a data URI and on a URL: $dataUri, $url; all the references of the one word './frag-body.dsl': $onThePath")
        } finally {
            edt { WriteCommandAction.runWriteCommandAction(project) { editor.document.deleteString(original.length, original.length + typed.length) } }
            commit(editor)
        }
    }

    private fun named(target: PsiElement?): String = when (target) {
        null -> "nothing"
        is PsiDirectory -> "directory " + target.name
        else -> "file " + (target as? PsiFile)?.name
    }

    private fun projectContentRoot(): VirtualFile =
        ProjectRootManager.getInstance(project).contentRoots.firstOrNull() ?: error("no content root")

    private fun projectWorkspaces(root: VirtualFile): List<VirtualFile> =
        root.children.filter { it.isDirectory && it != samples }.mapNotNull { it.findChild("workspace.dsl") }

    private fun goToPathInWorkspaces() {
        val workspaces = projectWorkspaces(projectContentRoot())
        if (workspaces.isEmpty()) {
            record("go-to-path-in-workspaces", "skipped", "no directory of the project has a workspace.dsl")
            return
        }
        val (paths, steps, unresolved) = ReadAction.computeBlocking<Triple<Int, Int, List<String>>, RuntimeException> {
            var count = 0
            var stepCount = 0
            val missing = ArrayList<String>()
            for (file in workspaces) {
                val psi = PsiManager.getInstance(project).findFile(file) ?: continue
                for (statement in PsiTreeUtil.collectElementsOfType(psi, StructurizrKeywordStatement::class.java)) {
                    val path = statement.arguments.firstOrNull { StructurizrPathReferences.pathIn(it) != null } ?: continue
                    if (path.references.isEmpty()) continue
                    count++
                    if (path.references[0].resolve() == null) missing += "${file.parent.name}/${file.name}: ${path.text}"
                    for (step in StructurizrPathReferences.directorySteps(path)) {
                        stepCount++
                        val reference = StructurizrPathReference(path, step, step)
                        if (reference.resolve() == null) missing += "${file.parent.name}/${file.name}: the step ${reference.canonicalText} of ${path.text}"
                    }
                }
            }
            Triple(count, stepCount, missing)
        }
        record("go-to-path-in-workspaces", if (paths > 0 && unresolved.isEmpty()) "ok" else "FAIL",
            "$paths paths in the workspace.dsl files of ${workspaces.size} workspaces name a file or directory, and $steps steps that end in '/' name their directory; " +
                if (unresolved.isEmpty()) "none names nothing" else "these name nothing: $unresolved")
    }

    private fun renameIncludedFile() {
        val editor = editor("workspace.dsl")
        val styles = psiFile("frag-styles.dsl") ?: error("no frag-styles.dsl in the samples")
        val usages = ReadAction.computeBlocking<List<String>, RuntimeException> {
            ReferencesSearch.search(styles).findAll().map { it.element.text }.sorted()
        }
        val includeLine = { text(editor).lineSequence().firstOrNull { "!include" in it && "styles.dsl" in it }?.trim() }
        val (thrown, forth) = renameFromDialog(styles, "renamed-styles.dsl")
        val line = includeLine()
        val renamed = psiFile("renamed-styles.dsl") != null && psiFile("frag-styles.dsl") == null
        record("rename-included-file",
            if (thrown == null && usages == listOf("frag-styles.dsl") && line?.startsWith("!include renamed-styles.dsl") == true && renamed) "ok" else "FAIL",
            "the IDE finds the path of frag-styles.dsl in ${usages.size} !include: $usages; renaming the file: ${thrown ?: forth.account(null)}; " +
                "the line reads \"$line\"; the file is renamed: $renamed")

        val renamedFile = psiFile("renamed-styles.dsl") ?: error("no renamed-styles.dsl in the samples")
        val (thrownBack, back) = renameFromDialog(renamedFile, "frag-styles.dsl")
        val lineBack = includeLine()
        val backAgain = psiFile("frag-styles.dsl") != null && psiFile("renamed-styles.dsl") == null
        record("rename-included-file-back",
            if (thrownBack == null && back.usages == 1 && lineBack?.startsWith("!include frag-styles.dsl") == true && backAgain) "ok" else "FAIL",
            "renaming the file back: ${thrownBack ?: back.account(null)}; " +
                "the line reads \"$lineBack\"; the file is named as before: $backAgain")
    }

    private fun sampleWords(): List<PsiElement> =
        VfsUtil.collectChildrenRecursively(samples ?: error("no samples")).filter { !it.isDirectory && it.extension == "dsl" }.flatMap { file ->
            PsiManager.getInstance(project).findFile(file)?.let { psi ->
                PsiTreeUtil.collectElements(psi) { it.node.elementType == StructurizrTokenTypes.WORD }.filterIsInstance<PsiElement>()
            }.orEmpty()
        }

    private fun place(element: PsiElement) = "${element.containingFile?.virtualFile?.name}:${element.textRange.startOffset}"

    private fun findUsages() {
        val (outcome, details) = ReadAction.computeBlocking<Pair<String, String>, RuntimeException> {
            val words = sampleWords()
            val definition = words.first { it.text == "client" && it.parent is StructurizrIdentifierAssignment }.parent
            val expected = words.filter { w -> StructurizrReferences.roleOf(w) != null && w.references.any { it.resolve() == definition } }.map(::place).toSet()
            val found = ReferencesSearch.search(definition).findAll().map { place(it.element) }.toSet()
            if (expected.isNotEmpty() && found == expected) {
                "ok" to "the IDE finds all ${found.size} usages of 'client'"
            } else {
                "FAIL" to "usages of 'client': expected ${expected.size}, found ${found.size}; missing=${expected - found} extra=${found - expected}; " +
                    "the word search of the IDE looks through ${filesWithClient()} files, the definition is a named element: ${definition is PsiNamedElement}"
            }
        }
        record("find-usages", outcome, details)
    }

    private fun filesWithClient(): Int {
        val files = HashSet<String>()
        PsiSearchHelper.getInstance(project).processElementsWithWord({ element, _ ->
            element.containingFile?.virtualFile?.url?.let(files::add)
            true
        }, GlobalSearchScope.projectScope(project), "client", UsageSearchContext.ANY, true)
        return files.size
    }

    private fun sampleTexts(): Map<String, String> = ReadAction.computeBlocking<Map<String, String>, RuntimeException> {
        samples?.children.orEmpty().filter { !it.isDirectory && it.extension == "dsl" }
            .associate { it.name to (FileDocumentManager.getInstance().getDocument(it)?.text ?: VfsUtilCore.loadText(it)) }
    }

    private fun rename() {
        val editor = editor("frag-views.dsl")
        val reference = text(editor).indexOf("client -> api \"calls\"")
        if (reference < 0) {
            record("rename", "FAIL", "no 'client -> api \"calls\"' in frag-views.dsl to put the caret on")
            return
        }
        caret(editor, reference + "clie".length)
        val (outcome, details) = renameForthAndBack(editor, "customer", ::sampleTexts)
        record("rename", outcome, details)
    }
}
