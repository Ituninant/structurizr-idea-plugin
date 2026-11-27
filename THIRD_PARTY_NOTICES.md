# Third-party notices

This plugin contains or derives from code of the following third-party projects.

## Structurizr DSL, by Jakub Jirák

- Source: https://github.com/JirakJ/structurizr-dsl-plugin
- License: Apache License 2.0, see `third_party/LICENSE-structurizr-dsl-plugin-Apache-2.0.txt`
- Notice: `third_party/NOTICE-structurizr-dsl-plugin.txt`

Used, with changes:

| In this plugin | Upstream package | Changes |
|---|---|---|
| `preview/` (except `preview/dsl`) | `preview` | Package renamed; the tool window id, the ids of the settings components and their storage file got a `WBBI` suffix; the CLI service and the export formats were not taken. |
| `preview/dsl/` | `preview/dsl` | Package renamed. |
| `settings/` | `settings` | Package renamed; component and storage names got a `WBBI` suffix. |
| `actions/RefreshPreviewAction.kt` | `actions/RefreshPreviewAction` | Package renamed. |
| `language/StructurizrIcons.kt` | `language/StructurizrIcons.kt` | Package renamed. |
| `resources/icons/` | `resources/icons/` | Unchanged, except the icons of the kinds of a model element (`person`, `software-system`, `container`, `component`, `relationship`), which are replaced, with `deployment-node` for `deployment` and `external-system` for `element`: these are not from upstream. |
| `META-INF/Structurizr-jcef.xml` | `META-INF/Structurizr-jcef.xml` | Unchanged. |
| Keyword lists in `navigation/StructurizrKeywords.kt` | `completion/StructurizrCompletionProvider` | Lists extracted and extended; the completion itself is new. |

## Structurizr DSL Language Support, by Dirk Groot

- Source: https://github.com/dirkgroot/structurizr-dsl-intellij-plugin
- License: MIT, see `third_party/LICENSE-structurizr-dsl-intellij-plugin-MIT.txt`

No source was copied. The highlighting in `highlighting/StructurizrHighlightingAnnotator.kt` follows the
rules of that plugin's annotator: colour by position in the statement, not by keyword table. It was
re-implemented and extended, so that words referring to model elements are identifiers too.
