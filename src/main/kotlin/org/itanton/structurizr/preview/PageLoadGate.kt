package org.itanton.structurizr.preview

class PageLoadGate(private val load: (String) -> Unit) {
    private var created = false
    private var latest: String? = null

    fun show(html: String) {
        latest = html
        if (created) load(html)
    }

    fun browserCreated() {
        if (created) return
        created = true
        latest?.let(load)
    }
}
