// SPDX-License-Identifier: LicenseRef-Mocha-1.0
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.mocharealm.bell.ios

import kotlinx.cinterop.*
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.NSUUID
import platform.posix.*

/** Cache housekeeping never follows a migrated directory alias or constructs
 * absolute child paths. Pinned dirfds remain bound across concurrent renames. */
internal object AppleRangeCacheDirectory {
    private val ownerKey = Regex("[0-9a-f]{64}")
    private val slotName = Regex("[0-9a-f]{32}[.][0-9]{1,6}[.]block")
    private val completeName = Regex("([0-9a-f]{32})[.]([0-9a-f]{64})[.]([0-9]{1,11})[.]([0-9]{1,12})[.]audio")
    private val partialName = Regex("[0-9a-f]{32}[.][0-9a-f]{64}[.][0-9a-f]{32}[.]part")
    private val policy = Regex("(?:(ready2|pending2|ready|pending):)?([0-9a-f]{32}):([0-9]{1,11})")
    private val dirs = O_RDONLY or O_CLOEXEC or O_DIRECTORY or O_NOFOLLOW
    private val input = O_RDONLY or O_CLOEXEC or O_NONBLOCK or O_NOFOLLOW
    private fun failure(): Nothing = throw CoreError("Storage")

    /** -1 denotes genuinely absent; a present symlink or non-directory is an error. */
    private fun openDirectory(owner: String, create: Boolean): Int {
        require(ownerKey.matches(owner))
        val base = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first() as String
        var fd = open(base, dirs)
        if (fd < 0) failure()
        try {
            for (name in listOf("Bell", "v1", owner, "stream-v1")) {
                var next = openat(fd, name, dirs)
                if (next < 0 && posix_errno() == ENOENT) {
                    if (!create) return -1
                    if (mkdirat(fd, name, 0x1c0u.convert()) != 0 && posix_errno() != EEXIST) failure()
                    next = openat(fd, name, dirs)
                }
                if (next < 0) failure()
                close(fd)
                fd = next
            }
            val result = fd
            fd = -1
            return result
        } finally { if (fd >= 0) close(fd) }
    }

    private fun policyText(dir: Int): String? {
        val fd = openat(dir, "policy", input)
        if (fd < 0) return if (posix_errno() == ENOENT) null else failure()
        try {
            val size = memScoped {
                val st = alloc<stat>()
                if (fstat(fd, st.ptr) != 0 || (st.st_mode.toUInt() and S_IFMT.toUInt()) != S_IFREG.toUInt() ||
                    st.st_nlink.toInt() != 1 || st.st_size !in 1L..64L) failure()
                st.st_size.toInt()
            }
            val bytes = ByteArray(size)
            bytes.usePinned { ptr ->
                var used = 0
                while (used < size) {
                    val n = read(fd, ptr.addressOf(used), (size-used).convert())
                    if (n < 0 && posix_errno() == EINTR) continue
                    if (n <= 0L) failure()
                    used += n.toInt()
                }
            }
            return bytes.decodeToString()
        } finally { close(fd) }
    }
    private fun sync(fd: Int) {
        while (fsync(fd) != 0) if (posix_errno() != EINTR) failure()
    }
    private fun publish(dir: Int, value: String) {
        val content = value.encodeToByteArray()
        require(content.size in 1..64)
        val tmp = ".policy-" + NSUUID().UUIDString
        val fd = openat(dir, tmp, O_WRONLY or O_CLOEXEC or O_CREAT or O_EXCL or O_NOFOLLOW, 0x180)
        if (fd < 0) failure()
        try {
            content.usePinned { ptr ->
                var used = 0
                while (used < content.size) {
                    val n = write(fd, ptr.addressOf(used), (content.size-used).convert())
                    if (n < 0 && posix_errno() == EINTR) continue
                    if (n <= 0L) failure()
                    used += n.toInt()
                }
            }
            sync(fd)
            if (renameat(dir, tmp, dir, "policy") != 0) failure()
            sync(dir)
        } finally { close(fd); unlinkat(dir, tmp, 0) }
    }
    private fun walkSlots(dir: Int, use: (String, Long) -> Unit) {
        // Open a separate file description so readdir cannot advance a pinned
        // directory handle subsequently reused for another operation.
        val scan = openat(dir, ".", dirs)
        if (scan < 0) failure()
        val entries = fdopendir(scan) ?: run { close(scan); failure() }
        try {
            memScoped {
                val st = alloc<stat>()
                while (true) {
                    set_posix_errno(0)
                    val e = readdir(entries)
                    if (e == null) { if (posix_errno() != 0) failure(); break }
                    val name = e.pointed.d_name.toKString()
                    if (!slotName.matches(name) && !completeName.matches(name) &&
                        !partialName.matches(name) && name != ".pending-block") continue
                    if (fstatat(dir, name, st.ptr, AT_SYMLINK_NOFOLLOW) != 0) {
                        if (posix_errno() == ENOENT) continue
                        failure()
                    }
                    // Never follow or discard an unrecognized node, and do not
                    // falsely mark a zero-budget purge complete when one remains.
                    if ((st.st_mode.toUInt() and S_IFMT.toUInt()) != S_IFREG.toUInt() ||
                        st.st_nlink.toInt() != 1 || st.st_size < 0) failure()
                    use(name, if (partialName.matches(name)) minOf(st.st_size, st.st_blocks * 512L) else st.st_size)
                }
            }
        } finally { closedir(entries) }
    }

    fun configure(owner: String, bytes: Long, clear: Boolean) {
        require(bytes in 0L..(5L * 1024 * 1024 * 1024))
        val fd = openDirectory(owner, create = true)
        var lock = -1
        try {
            // Darwin open-file-description lock, not a process-wide fcntl lock.
            // Only housekeeping waits. The native background writer tries once.
            do {
                lock = openat(fd, ".cleanup-lock", O_RDWR or O_CLOEXEC or O_CREAT or O_NOFOLLOW or O_EXLOCK, 0x180)
            } while (lock < 0 && posix_errno() == EINTR)
            if (lock < 0) failure()
            memScoped {
                val st = alloc<stat>()
                if (fstat(lock, st.ptr) != 0 || (st.st_mode.toUInt() and S_IFMT.toUInt()) != S_IFREG.toUInt() ||
                    st.st_nlink.toInt() != 1) failure()
            }
            val text = policyText(fd)
            val old = text?.let { policy.matchEntire(it) ?: failure() }
            val phase = old?.groupValues?.get(1) // empty = an older, unjournaled policy
            val oldBudget = old?.groupValues?.get(3)?.toLongOrNull()
            if (!clear && phase == "ready2" && oldBudget == bytes) return // O(1), no scan
            // v2 partitions the bounded cache between range slots and complete
            // objects. Retire v1 slots once; an interrupted v2 sweep resumes its
            // target, but explicit Clear always publishes a fresh epoch.
            val reuse = !clear && old != null && oldBudget == bytes && phase == "pending2"
            val epoch = if (reuse) old!!.groupValues[2] else NSUUID().UUIDString.replace("-", "").lowercase()
            val pending = "pending2:$epoch:$bytes"
            if (text != pending) publish(fd, pending)
            fun stale(name: String) = bytes == 0L || !name.startsWith("$epoch.")
            walkSlots(fd) { name, _ ->
                if (stale(name) && unlinkat(fd, name, 0) != 0 && posix_errno() != ENOENT) failure()
            }
            // Re-read, rather than relying on readdir offsets after removals.
            // Any failure retains pending for the next configure, same budget included.
            walkSlots(fd) { name, _ -> if (stale(name)) failure() }
            sync(fd)
            publish(fd, "ready2:$epoch:$bytes")
        } finally { if (lock >= 0) close(lock); close(fd) }
    }
    /** Only completely transferred, atomically published origin-zero objects.
     * A cache hit never needs server metadata/URL lookup; the owner and quality
     * are already hashed into the selected namespace. No untrusted path enters it.
     */
    fun completed(owner: String, entry: String): String? {
        require(ownerKey.matches(entry))
        val fd = openDirectory(owner, create = false)
        if (fd < 0) return null
        var lock = -1
        try {
            // Coordinate lookup + LRU touch with native eviction. Never claim
            // a path whose entry another writer already selected for deletion.
            do { lock = openat(fd, ".cleanup-lock", O_RDONLY or O_CLOEXEC or O_NOFOLLOW or O_SHLOCK) }
            while (lock < 0 && posix_errno() == EINTR)
            if (lock < 0) return null
            val lockValid = memScoped {
                val st = alloc<stat>()
                fstat(lock, st.ptr) == 0 && (st.st_mode.toUInt() and S_IFMT.toUInt()) == S_IFREG.toUInt() && st.st_nlink.toInt() == 1
            }
            if (!lockValid) return null
            val text = policyText(fd) ?: return null
            val ready = policy.matchEntire(text) ?: return null
            if (ready.groupValues[1] != "ready2") return null
            val epoch = ready.groupValues[2]
            val budget = ready.groupValues[3].toLongOrNull()?.takeIf { it > 0 } ?: return null
            val now = time(null)
            var selected: String? = null
            var selectedCreated = Long.MIN_VALUE
            var selectedNanos = Long.MIN_VALUE
            walkSlots(fd) { name, _ ->
                val fields = completeName.matchEntire(name) ?: return@walkSlots
                if (fields.groupValues[1] != epoch || fields.groupValues[2] != entry) return@walkSlots
                val size = fields.groupValues[3].toLongOrNull() ?: return@walkSlots
                val expiry = fields.groupValues[4].toLongOrNull() ?: return@walkSlots
                if (size <= 0 || size > budget || (expiry != 0L && (now <= 0 || expiry <= now))) return@walkSlots
                val media = openat(fd, name, input)
                if (media < 0) return@walkSlots
                try {
                    memScoped {
                        val st = alloc<stat>()
                        if (fstat(media, st.ptr) == 0 && (st.st_mode.toUInt() and S_IFMT.toUInt()) == S_IFREG.toUInt() &&
                            st.st_nlink.toInt() == 1 && st.st_size == size &&
                            (st.st_birthtimespec.tv_sec.toLong() > selectedCreated ||
                                (st.st_birthtimespec.tv_sec.toLong() == selectedCreated && st.st_birthtimespec.tv_nsec.toLong() > selectedNanos))) {
                            selected = name
                            selectedCreated = st.st_birthtimespec.tv_sec.toLong()
                            selectedNanos = st.st_birthtimespec.tv_nsec.toLong()
                        }
                    }
                } finally { close(media) }
            }
            val leaf = selected ?: return null
            // Refresh LRU while the same pinned directory is still valid.
            val media = openat(fd, leaf, input)
            if (media < 0) return null
            try {
                val valid = memScoped {
                    val st = alloc<stat>()
                    fstat(media, st.ptr) == 0 && (st.st_mode.toUInt() and S_IFMT.toUInt()) == S_IFREG.toUInt() &&
                        st.st_nlink.toInt() == 1 && st.st_size == completeName.matchEntire(leaf)?.groupValues?.get(3)?.toLongOrNull()
                }
                if (!valid || policyText(fd) != text) return null
                // Recent complete files receive an admission grace window in
                // native quota eviction. The open source pins its inode after admission.
                if (futimens(media, null) != 0) return null
            } finally { close(media) }
            val base = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first() as String
            return "$base/Bell/v1/$owner/stream-v1/$leaf"
        } finally { if (lock >= 0) close(lock); close(fd) }
    }

    fun usage(owner: String): Long {
        val fd = openDirectory(owner, create = false)
        if (fd < 0) return 0L
        try {
            var total = 0L
            walkSlots(fd) { _, bytes -> total += bytes }
            return total
        } finally { close(fd) }
    }
}
