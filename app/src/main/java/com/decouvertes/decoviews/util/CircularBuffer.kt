package com.decouvertes.decoviews.util

import kotlin.math.min

/**
 * High-performance Circular Buffer for raw T12 data.
 */
class CircularBuffer(private val capacity: Int = 1024 * 512) {
    private val buffer = ByteArray(capacity)
    private var head = 0
    private var tail = 0
    private var count = 0

    @Synchronized
    fun size(): Int = count

    @Synchronized
    fun availableSpace(): Int = capacity - count

    @Synchronized
    fun write(data: ByteArray, offset: Int, length: Int): Int {
        if (count == capacity) return 0
        val actualLen = min(availableSpace(), length)
        val spaceToEnd = capacity - tail
        val firstCopyLen = min(spaceToEnd, actualLen)
        System.arraycopy(data, offset, buffer, tail, firstCopyLen)
        tail = (tail + firstCopyLen) % capacity
        val remainingLen = actualLen - firstCopyLen
        if (remainingLen > 0) {
            System.arraycopy(data, offset + firstCopyLen, buffer, tail, remainingLen)
            tail = (tail + remainingLen) % capacity
        }
        count += actualLen
        return actualLen
    }

    @Synchronized
    fun read(out: ByteArray, offset: Int, length: Int): Int {
        if (count == 0) return 0
        val actualLen = min(count, length)
        val dataToEnd = capacity - head
        val firstCopyLen = min(dataToEnd, actualLen)
        System.arraycopy(buffer, head, out, offset, firstCopyLen)
        head = (head + firstCopyLen) % capacity
        val remainingLen = actualLen - firstCopyLen
        if (remainingLen > 0) {
            System.arraycopy(buffer, head, out, offset + firstCopyLen, remainingLen)
            head = (head + remainingLen) % capacity
        }
        count -= actualLen
        return actualLen
    }

    @Synchronized
    fun peek(index: Int): Byte {
        if (index >= count) return 0
        return buffer[(head + index) % capacity]
    }
}
