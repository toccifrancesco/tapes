package dev.claudio.tapes.store

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import dev.claudio.tapes.domain.Names
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** Where finished recordings go. A thing on it is known by its [String] address. */
interface Shelf {
    /** Makes an empty file and says where; the name may come out different if that one was just taken. */
    fun create(name: String, mime: String): String
    fun exists(address: String): Boolean
    /** Everything in it is replaced. When this returns, it is on the disk. */
    fun write(address: String, from: File)
    fun read(address: String): InputStream
    fun name(address: String): String
    fun names(): Set<String>
}

/**
 * Puts [built] there under a free name and reads it back. [ours]: an address got before, to write over instead of making another;
 * [made] is told a new one as soon as it exists.
 */
fun Shelf.add(built: File, base: String, extension: String, mime: String, ours: String? = null, made: (String) -> Unit = {}): String {
    val address = ours ?: names().mapTo(HashSet()) { it.lowercase() }.let { n -> create(Names.free(base, extension) { it.lowercase() in n }, mime) }.also(made)
    write(address, built)
    if (!read(address).use(::sum).contentEquals(built.inputStream().use(::sum))) throw IOException("the copy doesn't match")
    return address
}

private fun sum(s: InputStream): ByteArray {
    val d = MessageDigest.getInstance("SHA-256"); val b = ByteArray(1 shl 18)
    while (true) { val n = s.read(b); if (n < 0) return d.digest(); d.update(b, 0, n) }
}

/** A file as the folder shows it. */
data class Found(val address: String, val name: String, val size: Long, val modified: Long)

/** A folder picked in Android's own picker. */
class TreeShelf(private val context: Context, private val tree: Uri) : Shelf {
    private val cr get() = context.contentResolver
    private val root: Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    override fun create(name: String, mime: String): String =
        (attempt("create") { DocumentsContract.createDocument(cr, root, mime, name) }).toString()

    override fun exists(address: String): Boolean = runCatching { cr.query(Uri.parse(address), arrayOf(Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.moveToFirst() } }.getOrNull() == true

    override fun write(address: String, from: File) = attempt("write") {
        cr.openFileDescriptor(Uri.parse(address), "rwt")?.use { fd ->
            FileOutputStream(fd.fileDescriptor).use { out -> FileInputStream(from).use { it.copyTo(out, 1 shl 18) }; out.flush(); fd.fileDescriptor.sync() }
        }
    }

    override fun read(address: String): InputStream = attempt("read") { cr.openInputStream(Uri.parse(address)) }

    override fun name(address: String): String = attempt("name") { cr.query(Uri.parse(address), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }

    override fun names(): Set<String> = attempt("list") {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        cr.query(children, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c -> buildSet { while (c.moveToNext()) c.getString(0)?.let(::add) } }
    }

    /** Every sound in the folder, not in the folders inside it. */
    fun sounds(trash: Boolean = false): List<Found> = attempt("list") {
        val parent = if (trash) trash(false) ?: return emptyList() else root
        cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent)), arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
            buildList { while (c.moveToNext()) {
                val name = c.getString(1) ?: continue; val mime = c.getString(2).orEmpty()
                if (mime == Document.MIME_TYPE_DIR || !(mime.startsWith("audio/") || name.substringAfterLast('.', "").lowercase() in SOUNDS)) continue
                add(Found(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)).toString(), name, c.getLong(3), c.getLong(4)))
            } }
        }
    }

    /** The file itself gets the new name; its address changes with it. */
    fun rename(address: String, name: String): String = attempt("rename") { DocumentsContract.renameDocument(cr, Uri.parse(address), name) }.toString()

    /** A folder of ours next to the recordings. */
    private fun folder(name: String, make: Boolean, hide: Boolean = false): Uri? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val there = cr.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
            var id: String? = null; while (c.moveToNext()) if (c.getString(1) == name && c.getString(2) == Document.MIME_TYPE_DIR) id = c.getString(0); id
        }
        if (there != null) return DocumentsContract.buildDocumentUriUsingTree(tree, there)
        if (!make) return null
        // With an empty .nomedia, music players and galleries leave alone what is in there.
        return DocumentsContract.createDocument(cr, root, Document.MIME_TYPE_DIR, name)?.also { if (hide) runCatching { DocumentsContract.createDocument(cr, it, OTHER, ".nomedia") } }
    }
    private fun trash(make: Boolean) = folder(TRASH, make, hide = true)

    /** The languages downloaded, by file name. */
    fun models(): List<Found> = attempt("models") {
        val f = folder(MODELS, false) ?: return emptyList()
        cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(f)), arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
            buildList { while (c.moveToNext()) add(Found(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)).toString(), c.getString(1).orEmpty(), c.getLong(2), c.getLong(3))) }
        }
    }

    /** In place of one with the same name, if it was there. */
    fun addModel(name: String, from: File) {
        val there = models().firstOrNull { it.name == name }?.address
        write(there ?: attempt("model") { DocumentsContract.createDocument(cr, folder(MODELS, true) ?: throw IOException("no folder"), OTHER, name) }.toString(), from)
    }

    /** Into the trash, a folder next to the recordings, or [back] out of it. Never over another file: it takes a free name first. */
    fun trash(address: String, back: Boolean = false): String = attempt("trash") {
        val bin = trash(true) ?: throw IOException("no trash")
        val there = sounds(!back).mapTo(HashSet()) { it.name.lowercase() }; val here = sounds(back).mapTo(HashSet()) { it.name.lowercase() }
        val old = name(address)
        val free = Names.free(old.substringBeforeLast('.'), old.substringAfterLast('.', "")) { it.lowercase() in there || it.lowercase() in here && it != old }
        val from = if (free == old) Uri.parse(address) else Uri.parse(rename(address, free))
        DocumentsContract.moveDocument(cr, from, if (back) bin else root, if (back) root else bin)?.toString()
    }

    /** For good: only from the trash, when asked or after its thirty days, or among the languages. */
    fun delete(address: String) { attempt("delete") { DocumentsContract.deleteDocument(cr, Uri.parse(address)) } }

    /** The folder can be gone, on a card that was taken out, or no longer ours: all the same to who saves. */
    private inline fun <T : Any> attempt(what: String, body: () -> T?): T = try { body() ?: throw IOException("$what: nothing") } catch (e: IOException) { throw e } catch (e: Exception) { throw IOException(what, e) }

    companion object {
        const val TRASH = "Tapes trash"
        const val MODELS = "Transcription models"
        private const val OTHER = "application/octet-stream"
        private val SOUNDS = setOf("m4a", "flac", "mp3", "wav", "ogg", "opus", "aac", "amr", "3gp", "oga")
    }
}
