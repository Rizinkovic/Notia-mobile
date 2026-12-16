package com.notia.mobile.core

/**
 * A tiny diagram language the AI can write inside a ```diagram fence, drawn natively by the app (no images, works offline):
 *
 *     Start[Open the app] -> Check{Signed in?}
 *     Check -> Home[Home screen]: yes
 *     Check -> Login[Sign in]: no
 *     Login -> Home
 *
 * `[text]` is a box, `(text)` a rounded box, `{text}` a decision. A line is a chain of arrows; `: label` names the last arrow.
 * Plain Kotlin, tested on a PC.
 */
object Diagram {
    class Node(val id: String, var label: String, var shape: Char)       // 'b' box, 'r' round, 'd' decision
    class Edge(val from: Int, val to: Int, val label: String)
    class Model(val nodes: List<Node>, val edges: List<Edge>) {
        /** layer[i]: row of node i; slot[i]: position inside its row; rowSize[r]: how many nodes the row r has. */
        var layer = IntArray(0); var slot = IntArray(0); var rowSize = IntArray(0)
    }

    private val TOKEN = Regex("^\\s*([^\\[({]*?)\\s*(?:\\[(.*)]|\\((.*)\\)|\\{(.*)})?\\s*$")

    /** Never throws: a broken or hostile diagram is simply not drawn (it stays a code block). */
    fun parse(src: String): Model? = try { parseUnsafe(src.take(6000)) } catch (e: Throwable) { null }

    private fun parseUnsafe(src: String): Model? {
        val nodes = ArrayList<Node>(); val byId = HashMap<String, Int>(); val edges = ArrayList<Edge>()
        fun node(tok: String): Int? {
            val m = TOKEN.matchEntire(tok.trim()) ?: return null
            val id = m.groupValues[1].trim()
            val (label, shape) = when {
                m.groups[2] != null -> m.groupValues[2] to 'b'
                m.groups[3] != null -> m.groupValues[3] to 'r'
                m.groups[4] != null -> m.groupValues[4] to 'd'
                else -> "" to 'b'
            }
            if (id.isEmpty() && label.isEmpty()) return null
            val key = id.ifEmpty { label }
            val at = byId[key]
            if (at != null) { if (label.isNotEmpty()) { nodes[at].label = label.trim(); nodes[at].shape = shape }; return at }
            nodes.add(Node(key.take(60), label.trim().ifEmpty { key }.take(90), shape)); byId[key] = nodes.size - 1
            return nodes.size - 1
        }
        for (raw in src.lines().take(80)) {
            var line = raw.trim().take(240).replace("→", "->").replace("-->", "->")
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) continue
            var label = ""
            val colon = line.lastIndexOf(':')
            if (colon > 0 && line.indexOf("->") in 0 until colon && !line.substring(colon).contains("]") && !line.substring(colon).contains("}") && !line.substring(colon).contains(")")) { label = line.substring(colon + 1).trim(); line = line.substring(0, colon) }
            val parts = line.split("->")
            if (parts.size == 1) { node(parts[0]); continue }
            var prev = node(parts[0]) ?: continue
            for (k in 1 until parts.size) {
                val cur = node(parts[k]) ?: continue
                if (edges.size < 150) edges.add(Edge(prev, cur, if (k == parts.size - 1) label.take(40) else "")); prev = cur
            }
        }
        if (nodes.isEmpty() || nodes.size > 40) return null
        val m = Model(nodes, edges)
        layout(m)
        return m
    }

    /** Layers by longest path from the roots; an edge that would close a loop is ignored for placement (it is still drawn). */
    private fun layout(m: Model) {
        val n = m.nodes.size
        val out = Array(n) { ArrayList<Int>() }
        for (e in m.edges) if (e.from != e.to) out[e.from].add(e.to)
        val state = IntArray(n); val back = HashSet<Long>()
        fun dfs(u: Int) { state[u] = 1; for (v in out[u]) { if (state[v] == 1) back.add(u.toLong() * 1000 + v) else if (state[v] == 0) dfs(v) }; state[u] = 2 }
        val hasIn = BooleanArray(n); for (e in m.edges) if (e.from != e.to) hasIn[e.to] = true
        for (u in 0 until n) if (!hasIn[u] && state[u] == 0) dfs(u)
        for (u in 0 until n) if (state[u] == 0) dfs(u)
        val layer = IntArray(n)
        repeat(n) {
            for (e in m.edges) if (e.from != e.to && !back.contains(e.from.toLong() * 1000 + e.to) && layer[e.to] < layer[e.from] + 1) layer[e.to] = layer[e.from] + 1
        }
        val rows = (layer.maxOrNull() ?: 0) + 1
        val size = IntArray(rows); val slot = IntArray(n)
        for (i in 0 until n) slot[i] = size[layer[i]]++
        m.layer = layer; m.slot = slot; m.rowSize = size
    }
}
