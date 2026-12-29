// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import com.mocharealm.bell.data.playback.mediaHash
import com.mocharealm.bell.data.playback.mediaScope
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.UUID

private val hashSegment = Regex("[a-f0-9]{64}")
private val versionedFolder = Regex("v2-[a-f0-9]{64}")
private val quarantineFolder = Regex("retired-[a-f0-9]{32}")
private val rootDocuments = mapOf(
    "index.json" to "index", "downloads.json" to "downloads",
    "library.json" to "library", "playback.json" to "playback",
)
private val itemDocuments = mapOf("item.json" to "item", "lyrics.json" to "lyrics", "analysis.json" to "analysis")

private fun endpoint(session: Session): URI? {
    // A saved session still works offline, but a synthetic/unauthenticated
    // profile must not open another user's files or trigger old-scope cleanup.
    if (session.user.id.isBlank() || session.token.isBlank()) return null
    val uri = runCatching { URI(session.storageServer) }.getOrNull() ?: return null
    return uri.takeIf {
        (it.scheme.equals("http", true) || it.scheme.equals("https", true)) &&
            it.host != null && it.rawUserInfo == null && it.rawQuery == null && it.rawFragment == null
    }
}

internal fun offlineAccountScope(session: Session): String? {
    val uri = endpoint(session) ?: return null
    // Host/scheme are insensitive. A reverse-proxy deployment may have a case-sensitive path.
    val endpoint = uri.scheme.lowercase() + "://" + uri.host.lowercase() + ":" + uri.port +
        uri.rawPath.orEmpty().trimEnd('/')
    val fields = listOf(session.protocol.name, endpoint, session.user.id)
    return mediaHash(fields.joinToString("") { it.length.toString() + ":" + it })
}

/** Only folders with an unambiguous historic key may be paired with a new account. */
private fun ownsLegacy(session: Session): Boolean {
    val uri = endpoint(session) ?: return false
    return session.protocol in setOf(ServerProtocol.Plex, ServerProtocol.Subsonic) &&
        uri.rawPath.orEmpty().trimEnd('/').isEmpty()
}

private fun attrs(path: Path): BasicFileAttributes =
    Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS).also {
        // Windows junction/reparse objects are covered by isOther, including non-symlink junctions.
        check(!it.isSymbolicLink && !it.isOther)
    }

private fun validDirect(root: Path, name: String): Path {
    check(hashSegment.matches(name) || versionedFolder.matches(name) || quarantineFolder.matches(name))
    return root.resolve(name).normalize().also { check(it.parent == root) }
}

private fun checkedDescendant(abspath: Path, target: Path): BasicFileAttributes {
    check(target.startsWith(abspath))
    val info = attrs(target)
    check(target.toRealPath() == target)
    return info
}

private fun safeIo(block: () -> Unit) {
    try { block() } catch (_: IOException) {
        // Cleanup is retried using the same persisted identity when the account opens.
    } catch (_: SecurityException) {
        // Never try to bypass blocked paths.
    } catch (_: IllegalStateException) {
        // Unexpected path structure is not proof of ownership.
    }
}

private fun safePath(home: Path, rel: String): Path? {
    val parts = rel.split('/')
    if (parts.size == 1 && parts[0] !in rootDocuments) return null
    if (parts.size == 3 && (parts[0] != "items" || !hashSegment.matches(parts[1]) || parts[2] !in itemDocuments)) return null
    if (parts.size != 1 && parts.size != 3) return null
    var result = home
    for ((i, part) in parts.withIndex()) {
        result = result.resolve(part)
        if (!Files.exists(result, NOFOLLOW_LINKS)) return null
        val info = checkedDescendant(home, result)
        if (if (i == parts.lastIndex) !info.isRegularFile else !info.isDirectory) return null
    }
    return result
}

private fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

internal data class PreparedOfflineImport(val document: String, val complete: Boolean)

private fun sameSnapshot(path: Path, digest: String, modified: Long): Boolean =
    attrs(path).lastModifiedTime().toMillis() == modified && sha256(Files.readAllBytes(path)) == digest &&
        attrs(path).lastModifiedTime().toMillis() == modified

internal suspend fun loadOfflineHome(
    room: OfflineMediaDao,
    rootFile: File,
    session: Session,
    scope: String,
    prepare: (kind: String, item: String, text: String) -> PreparedOfflineImport?,
): File {
    val supplied = rootFile.toPath().toAbsolutePath().normalize()
    Files.createDirectories(supplied)
    check(attrs(supplied).isDirectory)
    val root = supplied.toRealPath()
    check(attrs(root).isDirectory)
    val legacyName = mediaScope(session)
    val legacy = validDirect(root, legacyName)
    val owned = ownsLegacy(session)
    val home = room.account(scope) ?: run {
        val mayImport = owned && room.purge(legacyName) == null &&
            room.folderReferences(legacyName) == 0 &&
            Files.exists(legacy, NOFOLLOW_LINKS) &&
            runCatching { checkedDescendant(root, legacy).isDirectory }.getOrDefault(false)
        val name = if (mayImport) legacyName else "v2-" + scope
        val documents = mutableListOf<OfflineDocumentRow>()
        val cleanup = mutableListOf<OfflineImportCleanupRow>()
        fun importOne(rel: String, kind: String, item: String) = safeIo {
            val file = safePath(legacy, rel) ?: return@safeIo
            val before = attrs(file)
            val bytes = Files.readAllBytes(file)
            val modified = before.lastModifiedTime().toMillis()
            if (attrs(file).lastModifiedTime().toMillis() != modified || bytes.size.toLong() != before.size()) return@safeIo
            val text = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            val prepared = prepare(kind, item, text) ?: return@safeIo
            documents += OfflineDocumentRow(scope, kind, item, prepared.document)
            // If unknown or credential-bearing fields were omitted, the original file
            // was not migrated in full and is not eligible for individual cleanup.
            if (prepared.complete)
                cleanup += OfflineImportCleanupRow(
                    scope, rel, sha256(bytes), sha256(prepared.document.toByteArray(Charsets.UTF_8)),
                    modified, kind, item,
                )
        }
        if (mayImport) {
            rootDocuments.forEach { (file, kind) -> importOne(file, kind, "") }
            safeIo {
                val items = legacy.resolve("items")
                if (Files.exists(items, NOFOLLOW_LINKS) && checkedDescendant(legacy, items).isDirectory) {
                    Files.newDirectoryStream(items).use { directories ->
                        for (dir in directories) {
                            val key = dir.fileName.toString()
                            if (!hashSegment.matches(key)) continue
                            itemDocuments.forEach { (file, kind) -> importOne("items/" + key + "/" + file, kind, key) }
                        }
                    }
                }
            }
        }
        room.initialize(OfflineAccountRow(scope, name), documents, cleanup)
    }
    val directory = validDirect(root, home.folder)
    if (!Files.exists(directory, NOFOLLOW_LINKS)) Files.createDirectory(directory)
    check(checkedDescendant(root, directory).isDirectory)
    cleanImported(room, directory, scope)
    if (!owned && home.folder != legacyName && room.folderReferences(legacyName) == 0) {
        try {
            processUnowned(room, root, legacy, legacyName)
        } catch (_: IOException) {
            // The claimed directory, if any, remains eligible for the exact same safe retry.
        } catch (_: SecurityException) {
            // Fail closed.
        } catch (_: IllegalStateException) {
            // Leave unexpected/unproven directory contents alone.
        }
    }
    return directory.toFile()
}

private suspend fun cleanImported(room: OfflineMediaDao, home: Path, scope: String) {
    for (receipt in room.pendingCleanup(scope)) {
        try {
            val file = safePath(home, receipt.relativePath)
            if (file == null) continue
            if (!sameSnapshot(file, receipt.sha256, receipt.modified)) continue
            if (!receipt.verified) {
                val text = room.read(scope, receipt.kind, receipt.item) ?: continue
                if (sha256(text.toByteArray(Charsets.UTF_8)) != receipt.storedSha256) continue
                room.putCleanup(receipt.copy(verified = true))
            }
            if (sameSnapshot(file, receipt.sha256, receipt.modified) && Files.deleteIfExists(file))
                room.finishCleanup(scope, receipt.relativePath, receipt.sha256)
        } catch (_: IOException) {
            // Keep the original and retry later.
        } catch (_: SecurityException) {
            // Keep the original and retry later.
        } catch (_: IllegalStateException) {
            // A path no longer satisfies the original ownership/boundary contract.
        }
    }
}

private fun dirIdentity(path: Path): String {
    val a = attrs(path)
    check(a.isDirectory)
    return a.creationTime().toString() + "|" + a.fileKey().toString()
}

private fun treeFingerprint(root: Path, paths: List<Path>): String {
    val identity = MessageDigest.getInstance("SHA-256")
    for (path in paths.sortedBy { root.relativize(it).toString() }) {
        val relative = root.relativize(path).joinToString("/")
        val a = attrs(path)
        val revision = if (a.isDirectory) "dir" else a.size().toString() + ":" + a.lastModifiedTime()
        identity.update((relative.length.toString() + ":" + relative + ":" + revision + "\n").toByteArray())
    }
    return identity.digest().toHexString()
}

private fun inspectTree(root: Path, current: Path, directory: Path, files: MutableList<Path>) {
    val a = checkedDescendant(root, current)
    val names = directory.relativize(current).map { it.toString() }
    val valid = when {
        current == directory -> a.isDirectory
        names.size == 1 && a.isDirectory -> names[0] in setOf("items", "art")
        names.size == 1 && a.isRegularFile -> names[0].removeSuffix(".new") in rootDocuments
        names.size == 2 && names[0] == "items" -> a.isDirectory && hashSegment.matches(names[1])
        names.size == 2 && names[0] == "art" ->
            a.isRegularFile && names[1].removeSuffix(".new").endsWith(".image") &&
                hashSegment.matches(names[1].removeSuffix(".new").removeSuffix(".image"))
        names.size == 3 && names[0] == "items" && hashSegment.matches(names[1]) && a.isRegularFile ->
            names[2].removeSuffix(".new") in itemDocuments || names[2] in setOf("audio.media", "audio.media.new", "audio.media.import")
        else -> false
    }
    check(valid) { "Unexpected file in old Bell media directory" }
    if (a.isDirectory) Files.newDirectoryStream(current).use { children ->
        children.forEach { inspectTree(root, it, directory, files) }
    }
    files.add(current)
}

private suspend fun processUnowned(room: OfflineMediaDao, root: Path, legacy: Path, name: String) {
    var claim = room.purge(name)
    if (claim?.completed == true) return
    if (claim == null) {
        if (!Files.exists(legacy, NOFOLLOW_LINKS)) return
        val paths = mutableListOf<Path>()
        inspectTree(root, legacy, legacy, paths)
        // Only recognize an old Bell scope if there's at least one app-created document/media.
        if (paths.none { Files.isRegularFile(it, NOFOLLOW_LINKS) }) return
        claim = room.authorizePurge(
            OfflineLegacyPurgeRow(
                name,
                "retired-" + UUID.randomUUID().toString().replace("-", ""),
                dirIdentity(legacy),
                treeFingerprint(legacy, paths),
            ),
        ) ?: return
        if (claim.completed) return
    }
    val retired = validDirect(root, claim.quarantineFolder)
    if (!Files.exists(retired, NOFOLLOW_LINKS)) {
        if (!Files.exists(legacy, NOFOLLOW_LINKS)) {
            room.finishPurge(name, claim.identity)
            return
        }
        if (dirIdentity(legacy) != claim.identity || room.folderReferences(name) != 0) return
        val current = mutableListOf<Path>()
        inspectTree(root, legacy, legacy, current)
        if (treeFingerprint(legacy, current) != claim.fingerprint) return
        Files.move(legacy, retired, ATOMIC_MOVE)
    }
    if (dirIdentity(retired) != claim.identity || room.folderReferences(name) != 0) return
    val files = mutableListOf<Path>()
    inspectTree(root, retired, retired, files)
    // The whole tree is proved eligible before deletion; never follow a link on retry either.
    for (path in files) {
        checkedDescendant(root, path)
        Files.delete(path)
    }
    room.finishPurge(name, claim.identity)
}
