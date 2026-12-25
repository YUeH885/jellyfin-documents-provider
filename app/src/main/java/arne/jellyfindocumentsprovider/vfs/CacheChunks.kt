package arne.jellyfindocumentsprovider.vfs

import io.objectbox.converter.PropertyConverter

class CacheChunks(
    private val innerList: MutableList<LongRange> = mutableListOf(),
) : List<LongRange> by innerList {
    init {
        if (innerList.isNotEmpty()) {
            val ranges = innerList.toList()
            innerList.clear()
            ranges.forEach(::add)
        }
    }

    @Synchronized
    fun add(element: LongRange) {
        if (element.isEmpty()) return
        // Ranges stay sorted and disjoint. Sequential writes usually extend just one range.
        val found = innerList.binarySearch { it.first.compareTo(element.first) }
        var index = if (found < 0) -found - 1 else found
        if (index > 0 && innerList[index - 1].last >= element.first - 1) index--
        var start = element.first
        var end = element.last
        if (index == size || innerList[index].first - 1 > end) {
            innerList.add(index, element)
            return
        }
        start = minOf(start, innerList[index].first)
        end = maxOf(end, innerList[index].last)
        while (index + 1 < size && innerList[index + 1].first - 1 <= end) {
            end = maxOf(end, innerList.removeAt(index + 1).last)
        }
        innerList[index] = start..end
    }

    @Synchronized
    fun offsetInChunks(offset: Long): LongRange? {
        val index = innerList.binarySearch {
            when {
                offset < it.first -> 1
                offset > it.last -> -1
                else -> 0
            }
        }
        return innerList.getOrNull(index)
    }

    @Synchronized
    fun nextStartAfter(offset: Long): Long? {
        val found = innerList.binarySearch { it.first.compareTo(offset + 1) }
        val index = if (found < 0) -found - 1 else found
        return innerList.getOrNull(index)?.first
    }

    @Synchronized
    fun snapshot(): CacheChunks = CacheChunks(innerList.toMutableList())
}

class CacheChunksConverter : PropertyConverter<CacheChunks, String> {
    override fun convertToEntityProperty(databaseValue: String?): CacheChunks {
        return CacheChunks(innerList = databaseValue?.split(';')?.filter { it.isNotBlank() }
            ?.map {
                val split = it.split(',').map { s -> s.trim().toLong() }
                split[0]..split[1]
            }?.toMutableList() ?: mutableListOf())
    }

    override fun convertToDatabaseValue(cc: CacheChunks?): String {
        return cc?.joinToString(";") {
            it.first.toString() + "," + it.last
        } ?: ""
    }
}
