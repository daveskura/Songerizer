package com.songerizer.data.repository

/**
 * Structured constraints on the songs table, shared by Einstein's Explore screen: the plain
 * browse path (SongRepository.getFilteredSongs) and the semantic path
 * (EinsteinRepository.searchFiltered) both turn this into the same SQL WHERE clause via
 * [toSqlWhere], so "genre = Rock, 1965-1979, rank 1-3, under 4 min" means the same thing
 * whether or not there's also a semantic prompt ranking the survivors.
 */
data class SongFilter(
    val genres: Set<String> = emptySet(),
    val keys: Set<String> = emptySet(),
    val yearMin: Int? = null,
    val yearMax: Int? = null,
    val durationMinMs: Long? = null,
    val durationMaxMs: Long? = null,
    val rankMin: Int? = null,
    val rankMax: Int? = null,
    val artistContains: String? = null,
) {
    val isEmpty: Boolean
        get() = genres.isEmpty() && keys.isEmpty() && yearMin == null && yearMax == null &&
            durationMinMs == null && durationMaxMs == null && rankMin == null && rankMax == null &&
            artistContains.isNullOrBlank()

    /**
     * Returns a WHERE-clause body and its bind args. When nothing is set the body is "1" so
     * callers can always splice it in as `WHERE $body`.
     */
    fun toSqlWhere(): Pair<String, List<Any?>> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<Any?>()

        if (genres.isNotEmpty()) {
            clauses.add("genre IN (${genres.joinToString(",") { "?" }})")
            args.addAll(genres)
        }
        if (keys.isNotEmpty()) {
            clauses.add("song_key IN (${keys.joinToString(",") { "?" }})")
            args.addAll(keys)
        }
        yearMin?.let { clauses.add("year >= ?"); args.add(it) }
        yearMax?.let { clauses.add("year <= ?"); args.add(it) }
        durationMinMs?.let { clauses.add("duration_ms >= ?"); args.add(it) }
        durationMaxMs?.let { clauses.add("duration_ms <= ?"); args.add(it) }
        // rank is TEXT holding "1".."10" or "" -- NULLIF+CAST so "" and NULL both drop out.
        rankMin?.let { clauses.add("CAST(NULLIF(`rank`, '') AS INTEGER) >= ?"); args.add(it) }
        rankMax?.let { clauses.add("CAST(NULLIF(`rank`, '') AS INTEGER) <= ?"); args.add(it) }
        artistContains?.takeIf { it.isNotBlank() }?.let {
            clauses.add("artist LIKE ?")
            args.add("%${it.trim()}%")
        }

        return if (clauses.isEmpty()) "1" to emptyList() else clauses.joinToString(" AND ") to args
    }
}
