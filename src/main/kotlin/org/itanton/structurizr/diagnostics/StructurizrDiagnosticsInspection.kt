package org.itanton.structurizr.diagnostics

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.TokenType
import com.intellij.psi.util.PsiTreeUtil
import org.itanton.structurizr.index.StructurizrWorkspaceIndex
import org.itanton.structurizr.language.StructurizrBlock
import org.itanton.structurizr.language.StructurizrFile
import org.itanton.structurizr.language.StructurizrIdentifierAssignment
import org.itanton.structurizr.language.StructurizrKeywordStatement
import org.itanton.structurizr.language.StructurizrLanguage
import org.itanton.structurizr.language.StructurizrRelationship
import org.itanton.structurizr.language.StructurizrScriptBlock
import org.itanton.structurizr.language.StructurizrTokenTypes
import org.itanton.structurizr.navigation.ReferenceRole
import org.itanton.structurizr.navigation.StructurizrReferences

class StructurizrDiagnosticsInspection : LocalInspectionTool() {
    override fun getShortName(): String = SHORT_NAME

    override fun getGroupDisplayName(): String = "Structurizr DSL"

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
            val attached = word.references.firstNotNullOfOrNull { it.resolve() }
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
            val arrowEnd = arrow.textRange.endOffset
            val after = StructurizrReferences.contextAt(file, if (file.text.getOrNull(arrowEnd) in listOf('\n', '\r')) arrowEnd else arrowEnd + 1)
            val excludedOk = after.excluded?.text == relationship.source?.text
            if (after.role != ReferenceRole.RELATIONSHIP_DESTINATION || !excludedOk) {
                mismatches++
                messages += "DIAG mismatch after-arrow @${lineOf(file, arrow)} got=${after.role} excluded=${after.excluded?.text}"
            }
        }
        messages += "DIAG completionChecked=$checked mismatches=$mismatches"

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

        for (offset in lineEnds(file)) {
            val context = StructurizrReferences.contextAt(file, offset)
            if (context.role != null) {
                messages += "DIAG completion@${lineOf(file, offset)} role=${context.role} keywords=${context.keywords.size} " +
                    "excluded=${context.excluded?.text ?: "-"}"
            }
        }

        messages += StructurizrSampleChecks(file, counts).run()
        if (file.text.startsWith("//== file")) messages += "DIAG tree ${file.name}: " + statementsOf(file)
        return messages
    }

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
