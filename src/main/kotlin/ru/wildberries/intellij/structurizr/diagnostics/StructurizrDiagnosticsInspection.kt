package ru.wildberries.intellij.structurizr.diagnostics

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.TokenType
import com.intellij.psi.util.PsiTreeUtil
import ru.wildberries.intellij.structurizr.index.StructurizrWorkspaceIndex
import ru.wildberries.intellij.structurizr.language.StructurizrBlock
import ru.wildberries.intellij.structurizr.language.StructurizrFile
import ru.wildberries.intellij.structurizr.language.StructurizrIdentifierAssignment
import ru.wildberries.intellij.structurizr.language.StructurizrKeywordStatement
import ru.wildberries.intellij.structurizr.language.StructurizrLanguage
import ru.wildberries.intellij.structurizr.language.StructurizrRelationship
import ru.wildberries.intellij.structurizr.language.StructurizrScriptBlock
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes
import ru.wildberries.intellij.structurizr.navigation.ReferenceRole
import ru.wildberries.intellij.structurizr.navigation.StructurizrReferences

/**
 * Internal, not loaded in normal installations (see `Structurizr-diagnostics.xml`):
 * reports what the plugin understands about a file as inspection messages, so that the headless
 * `inspect` command can be used to check the plugin against a real repository.
 *
 * Every message starts with `DIAG`; the reader of the report is `verify-plugin.sh` in the repository.
 */
class StructurizrDiagnosticsInspection : LocalInspectionTool() {
    override fun getShortName(): String = SHORT_NAME

    override fun getGroupDisplayName(): String = "Structurizr DSL WBBI"

    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = object : PsiElementVisitor() {
        override fun visitFile(file: PsiFile) {
            if (file !is StructurizrFile) return
            val anchor = PsiTreeUtil.getDeepestFirst(file)
            for (message in report(file)) holder.registerProblem(anchor, message)
        }
    }

    private fun report(file: StructurizrFile): List<String> {
        val messages = ArrayList<String>()
        val index = StructurizrWorkspaceIndex.of(file.project)

        var keywords = 0
        var assignments = 0
        var relationships = 0
        var blocks = 0
        var scripts = 0
        var errors = 0
        PsiTreeUtil.processElements(file) { element ->
            when (element) {
                is StructurizrKeywordStatement -> keywords++
                is StructurizrIdentifierAssignment -> assignments++
                is StructurizrRelationship -> relationships++
                is StructurizrBlock -> blocks++
                is StructurizrScriptBlock -> scripts++
            }
            if (element.node.elementType == TokenType.ERROR_ELEMENT) errors++
            true
        }
        val counts = StatementCounts(keywords, assignments, relationships, blocks, scripts, errors)
        messages += "DIAG file lines=${lineOf(file, file.textLength)} keyword=$keywords assignment=$assignments " +
            "relationship=$relationships block=$blocks script=$scripts errorElements=$errors"

        val elements = index.elementsVisibleFrom(file)
        val contexts = index.workspace.includeContextsOf(file.virtualFile.url)
        messages += "DIAG index visibleElements=${elements.size} contexts=${contexts.sorted()} " +
            "kinds=${elements.map { it.kind.lowercase() }.distinct().sorted()}"

        var references = 0
        var resolved = 0
        for (word in words(file)) {
            val role = StructurizrReferences.roleOf(word) ?: continue
            references++
            val attached = word.references.mapNotNull { it.resolve() }.firstOrNull()
            if (attached != null) {
                resolved++
            } else {
                val direct = StructurizrElementReferenceProbe.resolve(word)
                messages += "DIAG unresolved ${word.text}@${lineOf(file, word)}:${role.name}" +
                    " refs=${word.references.size}" +
                    " type=${word.node.elementType} lang=${word.language.id} fileLang=${word.containingFile?.language?.id}" +
                    " parent=${word.parent?.node?.elementType}" +
                    " direct=${direct?.let { "${it.containingFile?.name}:${lineOf(it.containingFile!!, it)}" }}"
            }
        }
        messages += "DIAG references total=$references resolved=$resolved"

        // Completion inside a word must offer the same role the word has; completion right after an
        // arrow must offer the destination of that relationship.
        var checked = 0
        var mismatches = 0
        for (word in words(file)) {
            val role = StructurizrReferences.roleOf(word) ?: continue
            checked++
            val inside = StructurizrReferences.contextAt(file, word.textRange.startOffset + 1)
            if (inside.role != role) {
                mismatches++
                messages += "DIAG mismatch inside ${word.text}@${lineOf(file, word)} expected=$role got=${inside.role}"
            }
        }
        for (relationship in relationshipsIn(file)) {
            val arrow = relationship.arrow ?: continue
            checked++
            // The caret right after the arrow: before the space, or before the line break when there is none.
            val arrowEnd = arrow.textRange.endOffset
            val after = StructurizrReferences.contextAt(file, if (file.text.getOrNull(arrowEnd) in listOf('\n', '\r')) arrowEnd else arrowEnd + 1)
            val excludedOk = after.excluded?.text == relationship.source?.text
            if (after.role != ReferenceRole.RELATIONSHIP_DESTINATION || !excludedOk) {
                mismatches++
                messages += "DIAG mismatch after-arrow @${lineOf(file, arrow)} got=${after.role} excluded=${after.excluded?.text}"
            }
        }
        messages += "DIAG completionChecked=$checked mismatches=$mismatches"

        // Every prefix of the text, as while typing, and the text with single characters removed must
        // parse without breaking the tree. A broken tree is reported by the IDE itself in its log
        // ("Unbalanced tree"); the verification script looks for it there.
        var partial = 0
        val factory = PsiFileFactory.getInstance(file.project)
        val text = file.text
        var offset = 0
        while (offset <= text.length) {
            factory.createFileFromText("prefix.dsl", StructurizrLanguage, text.substring(0, offset))
            partial++
            offset += 5
        }
        for (i in text.indices) {
            if (text[i] in "{}=\"\\\n!-") {
                factory.createFileFromText("cut.dsl", StructurizrLanguage, text.removeRange(i, i + 1))
                partial++
            }
        }
        messages += "DIAG partialTexts parsed=$partial"

        // Completion at the end of every non-blank line: what the caret sees after the last character.
        for (offset in lineEnds(file)) {
            val context = StructurizrReferences.contextAt(file, offset)
            if (context.role != null) {
                messages += "DIAG completion@${lineOf(file, offset)} role=${context.role} keywords=${context.keywords.size} " +
                    "excluded=${context.excluded?.text ?: "-"}"
            }
        }

        // The checks written into the file, see StructurizrSampleChecks.
        messages += StructurizrSampleChecks(file, counts).run()
        // The statements of a sample, in document order, for whoever reads a failed check.
        if (file.text.startsWith("//== file")) messages += "DIAG tree ${file.name}: " + statementsOf(file)
        return messages
    }

    /** Every statement of the file with its first word, blocks in brackets, in document order. */
    private fun statementsOf(file: PsiFile): String {
        val out = ArrayList<String>()

        fun walk(element: PsiElement) {
            var child = element.firstChild
            while (child != null) {
                when (child) {
                    is StructurizrKeywordStatement -> {
                        out += "K(${child.keywordText ?: "-"})"
                        walk(child)
                    }
                    is StructurizrIdentifierAssignment -> {
                        out += "A(${child.identifier?.text})"
                        walk(child)
                    }
                    is StructurizrRelationship -> {
                        out += "R(${child.source?.text ?: "-"}->${child.destination?.text})"
                        walk(child)
                    }
                    is StructurizrScriptBlock -> out += "SCRIPT"
                    is StructurizrBlock -> {
                        out += "("
                        walk(child)
                        out += ")"
                    }
                    else -> walk(child)
                }
                child = child.nextSibling
            }
        }

        walk(file)
        return out.joinToString(" ")
    }

    private fun relationshipsIn(file: StructurizrFile): List<StructurizrRelationship> =
        PsiTreeUtil.collectElements(file) { it is StructurizrRelationship }.filterIsInstance<StructurizrRelationship>()

    private fun words(file: StructurizrFile): List<PsiElement> =
        PsiTreeUtil.collectElements(file) { it.node.elementType == StructurizrTokenTypes.WORD }.filterIsInstance<PsiElement>()

    /** Offsets just past the last non-blank character of every non-blank line. */
    private fun lineEnds(file: StructurizrFile): List<Int> {
        val text = file.text
        val ends = ArrayList<Int>()
        var start = 0
        for (line in text.lineSequence()) {
            val lineEnd = start + line.length
            var end = lineEnd
            while (end > start && text[end - 1].isWhitespace()) end--
            if (end > start) ends += end
            start = lineEnd + 1
        }
        return ends
    }

    private fun lineOf(file: PsiFile, element: PsiElement): Int = lineOf(file, element.textRange.startOffset)

    private fun lineOf(file: PsiFile, offset: Int): Int = file.text.substring(0, minOf(offset, file.textLength)).count { it == '\n' } + 1

    companion object {
        const val SHORT_NAME = "StructurizrDiagnostics"
    }
}
