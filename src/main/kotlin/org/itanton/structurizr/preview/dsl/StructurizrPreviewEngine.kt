package org.itanton.structurizr.preview.dsl

data class ViewOption(val key: String, val label: String, val isDefault: Boolean = false) {
    override fun toString(): String = label
}

data class PreviewResult(val views: List<ViewOption>, val selectedKey: String?, val svg: String)

object StructurizrPreviewEngine {
    fun parse(dsl: String, includeResolver: (String) -> ResolvedInclude? = { null }): DslWorkspace =
        DslWorkspaceParser(includeResolver).parse(dsl)

    fun viewOptions(ws: DslWorkspace): List<ViewOption> = ws.views.map { view ->
        val scope = ws.resolve(view.scope)?.name ?: view.scope?.takeIf { it != "*" }
        val subject = listOfNotNull(scope, ws.environmentName(view.environment)).joinToString(" – ")
        val type = view.type.displayName + if (subject.isNotEmpty()) ": $subject" else ""
        val label = when {
            view.generated -> "$type (auto)"
            view.title.isNotBlank() -> "${view.key} — ${view.title}"
            else -> "${view.key} — $type"
        }
        ViewOption(view.key, label, view.isDefault)
    }

    fun render(dsl: String, viewKey: String?, includeResolver: (String) -> ResolvedInclude? = { null }): PreviewResult =
        render(parse(dsl, includeResolver), viewKey)

    fun render(ws: DslWorkspace, viewKey: String?): PreviewResult {
        val (view, diagram) = diagram(ws, viewKey)
        return PreviewResult(viewOptions(ws), view?.key, SvgDiagramRenderer.render(diagram))
    }

    private fun diagram(ws: DslWorkspace, viewKey: String?): Pair<DslView?, ViewDiagram> {
        val view = ws.findView(viewKey) ?: ws.views.firstOrNull { it.isDefault } ?: ws.views.firstOrNull()
        val diagram = if (view != null) {
            ViewDiagramBuilder(ws).build(view)
        } else {
            ViewDiagram(ws.name, ws.description, emptyList(), emptyList(), message = NO_CONTENT)
        }
        return view to diagram
    }

    private const val NO_CONTENT = "The workspace defines no elements or views yet."
}
