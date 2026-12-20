package io.github.reosam.rex.listen

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode
import io.github.reosam.rex.article.NOTE_SCHEME
import io.github.reosam.rex.article.RewrittenPost
import io.github.reosam.rex.article.decodeRexPart
import io.github.reosam.rex.data.ReaderPost

// What Listening speaks (M7 Part 1): the post the reader shows, cut into sentences. The script is made from
// the body after the reader's cleaning and rewriting (rewritePost), the same HTML the web view shows, so
// what is spoken matches the screen word for word and each sentence can be found on the page.

/**
 * One sentence to speak.
 *
 * [pageText] is the sentence exactly as the page shows it (footnote markers included, spaces collapsed),
 * for the reader's find highlight; it is null for the words Rex adds itself ("by …", "Table skipped.",
 * "Footnote."), which are on no page. [spoken] is what the voice says, never empty or longer than
 * [SPEECH_LIMIT]. [paragraph] counts from 0 over the whole script (title, byline, then the body; each
 * skipped block and each footnote is a paragraph of its own). [language] picks the voice.
 */
data class SpeechItem(
    val pageText: String?,
    val spoken: String,
    val paragraph: Int,
    val language: SpeechLanguage,
)

/** A post's sentences in speaking order. */
data class SpeechScript(val items: List<SpeechItem>) {
    val size: Int get() = items.size

    /** How many paragraphs the script has. */
    val paragraphs: Int get() = items.lastOrNull()?.let { it.paragraph + 1 } ?: 0

    /** The first item of the paragraph after item [index]'s, or null when it is in the last paragraph. */
    fun nextParagraphStart(index: Int): Int? {
        val p = items.getOrNull(index)?.paragraph ?: return null
        return items.indexOfFirst { it.paragraph > p }.takeIf { it >= 0 }
    }

    /**
     * Where "back a paragraph" goes from item [index], as a podcast app's back button does: the start of
     * its own paragraph, or, when it is already there, the start of the one before.
     */
    fun previousParagraphStart(index: Int): Int {
        val item = items.getOrNull(index) ?: return 0
        val own = items.indexOfFirst { it.paragraph == item.paragraph }
        if (own < index) return own
        val before = items.lastOrNull { it.paragraph < item.paragraph } ?: return 0
        return items.indexOfFirst { it.paragraph == before.paragraph }
    }
}

/** Spoken in place of a table, a code block and a displayed formula. */
const val TABLE_SKIPPED = "Table skipped."
const val CODE_SKIPPED = "Code skipped."
const val FORMULA_SKIPPED = "Formula skipped."

/** Spoken before each footnote's text, when footnotes are read. */
const val FOOTNOTE_INTRO = "Footnote."

/** Spoken for a formula inside a sentence, which would make no sense read out. */
private const val INLINE_FORMULA = "formula"

/** The script for [post] as the reader shows it: [shown] is its rewritten body (feed or full article). */
fun speechScript(post: ReaderPost, shown: RewrittenPost, readFootnotes: Boolean): SpeechScript =
    speechScript(post.title, post.author, post.feedTitle, shown, readFootnotes)

/**
 * The script for a post: [title], then "by" [author] and [blogTitle], then [shown]'s body. Footnote
 * markers are never spoken; the notes' own text at the foot of the post is skipped, and with
 * [readFootnotes] each note is read after the paragraph that first cites it, introduced as "Footnote.".
 * Never throws: a body that can't be read gives a script of the title and byline alone.
 */
fun speechScript(
    title: String,
    author: String,
    blogTitle: String,
    shown: RewrittenPost,
    readFootnotes: Boolean,
    limit: Int = SPEECH_LIMIT,
): SpeechScript = try {
    buildSpeechScript(title, author, blogTitle, shown, readFootnotes, limit)
} catch (e: Throwable) {
    buildSpeechScript(title, author, blogTitle, RewrittenPost(""), readFootnotes = false, limit = limit)
}

/** The same, throwing what the body's reading throws; for tests. */
internal fun buildSpeechScript(
    title: String,
    author: String,
    blogTitle: String,
    shown: RewrittenPost,
    readFootnotes: Boolean,
    limit: Int = SPEECH_LIMIT,
): SpeechScript {
    val b = ScriptBuilder(shown, readFootnotes, limit)
    b.title(title.trim())
    b.byline(author.trim(), blogTitle.trim())
    b.walkBody(Ksoup.parseBodyFragment(shown.body).body())
    return SpeechScript(b.items.toList())
}

/** Elements that start and end a paragraph of their own. */
private val BLOCKS = setOf(
    "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "li", "ul", "ol", "dl", "dt", "dd", "blockquote", "figure",
    "figcaption", "section", "article", "header", "footer", "aside", "nav", "main", "address", "details",
    "summary", "center", "caption",
)

/** Elements with nothing to say: pictures and players. Their fallback text, if any, isn't shown either. */
private val SILENT = setOf("img", "picture", "source", "video", "audio", "iframe", "svg", "canvas", "wbr")

/** Ruby's pronunciation guides: shown above the text, so on the page, but not read a second time. */
private val SHOWN_NOT_SPOKEN = setOf("rt", "rp")

private class ScriptBuilder(private val post: RewrittenPost, private val readFootnotes: Boolean, private val limit: Int) {
    val items = mutableListOf<SpeechItem>()
    private var paragraph = 0
    private var current = Paragraph()
    private val notesRead = mutableSetOf<String>()

    /** The notes' plain text, to know the notes' own blocks at the foot of the body when no id marks them. */
    private val noteTexts: List<String> = post.notes.values.mapNotNull { note ->
        runCatching { collapse(Ksoup.parseBodyFragment(note.html).body().text()).trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** Set once the walk has reached the first note's own place: what follows may be the notes. */
    private var inNotesArea = false

    fun title(title: String) {
        if (title.isEmpty()) return
        current.text(title)
        flush()
    }

    fun byline(author: String, blog: String) {
        val who = listOf(author, blog).filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        if (who.isEmpty()) return
        added("by " + who.joinToString(", "))
    }

    fun walkBody(body: Element) {
        for (n in body.childNodes()) walk(n, inNote = false)
        flush()
    }

    /** A paragraph of Rex's own words, on no page. */
    private fun added(spoken: String) {
        flush()
        val index = paragraph++
        for (s in sentences(spoken, limit)) items += SpeechItem(null, s, index, speechLanguageOf(s))
    }

    private fun walk(node: Node, inNote: Boolean) {
        when (node) {
            is TextNode -> current.text(node.getWholeText())
            is Element -> element(node, inNote)
            else -> {}
        }
    }

    private fun children(e: Element, inNote: Boolean) {
        for (n in e.childNodes()) walk(n, inNote)
    }

    private fun element(e: Element, inNote: Boolean) {
        val tag = e.tagName().lowercase()
        markerIds(e)?.let { ids ->
            current.marker(collapse(e.text()))
            current.cites += ids
            return
        }
        if (!inNote && isNotesBlock(e)) {
            inNotesArea = true
            return
        }
        when {
            tag in SILENT -> {}
            tag in SHOWN_NOT_SPOKEN -> current.marker(collapse(e.text()))
            tag == "br" -> current.text(" ")
            tag == "hr" -> flush()
            tag == "pre" -> added(CODE_SKIPPED)
            tag == "table" -> added(TABLE_SKIPPED)
            tag == "math" -> if (isDisplayed(e)) added(FORMULA_SKIPPED) else current.replaced(collapse(e.text()), " $INLINE_FORMULA ")
            tag in BLOCKS || e.hasClass("rex-embed") -> {
                if (!inNote && inNotesArea && isNoteText(e)) return
                flush()
                children(e, inNote)
                flush()
            }
            else -> children(e, inNote)
        }
    }

    /**
     * A footnote's own place at the foot of the post: the element with its id (a list item, or Substack's
     * numbered link), and the footnote containers sites mark with a class or role.
     */
    private fun isNotesBlock(e: Element): Boolean {
        if (e.id().isNotEmpty() && e.id() in post.notes) return true
        if (e.tagName() == "a" && e.attr("name").let { it.isNotEmpty() && it in post.notes }) return true
        if (post.notes.isEmpty()) return false
        if (e.hasClass("footnotes") || e.hasClass("footnote")) return true
        val role = e.attr("role")
        return role == "doc-endnotes" || role == "doc-footnote"
    }

    /** A block after the first note whose text is part of a note's: the rest of a note without its own element. */
    private fun isNoteText(e: Element): Boolean {
        val text = collapse(e.text()).trim()
        if (text.isEmpty()) return false
        return noteTexts.any { it.contains(text) }
    }

    /**
     * The notes a footnote marker cites, or null when [e] isn't one: a `rex-note:` link, or a superscript
     * holding nothing but such links and brackets around them.
     */
    private fun markerIds(e: Element): List<String>? {
        val tag = e.tagName().lowercase()
        if (tag == "a") {
            val href = e.attr("href")
            if (!href.startsWith(NOTE_SCHEME)) return null
            return listOf(decodeRexPart(href.removePrefix(NOTE_SCHEME)))
        }
        if (tag != "sup") return null
        val links = e.select("a[href^='$NOTE_SCHEME']")
        if (links.isEmpty()) return null
        var rest = e.text()
        for (a in links) rest = rest.replace(a.text(), "")
        if (rest.any { it.isLetterOrDigit() }) return null
        return links.map { decodeRexPart(it.attr("href").removePrefix(NOTE_SCHEME)) }
    }

    /** A formula shown on its own line: displayed, or in the scrolling box the rewriting gives those. */
    private fun isDisplayed(math: Element): Boolean =
        math.attr("display").equals("block", ignoreCase = true) || math.parent()?.hasClass("rex-scroll") == true

    /** Ends the paragraph being gathered; then, when footnotes are read, the notes it cited. */
    fun flush() {
        val p = current
        current = Paragraph()
        val said = p.sentences(limit)
        if (said.isNotEmpty()) {
            val index = paragraph++
            for ((page, spoken) in said) items += SpeechItem(page, spoken, index, speechLanguageOf(spoken))
        }
        if (readFootnotes) for (id in p.cites) readNote(id)
    }

    private fun readNote(id: String) {
        if (!notesRead.add(id)) return
        val note = post.notes[id] ?: return
        val body = runCatching { Ksoup.parseBodyFragment(note.html).body() }.getOrNull() ?: return
        val before = items.size
        val first = paragraph
        items += SpeechItem(null, FOOTNOTE_INTRO, first, SpeechLanguage.Default)
        for (n in body.childNodes()) walk(n, inNote = true)
        flush()
        // A note with nothing to say (a picture alone) isn't introduced
        if (paragraph == first) items.removeAt(before)
        // The introduction belongs to the note's first paragraph; if the note was only a skipped block,
        // that block took the number, and the introduction already carries it
    }
}

/**
 * One paragraph being gathered: the text as the page shows it and the text to speak, kept side by side so a
 * sentence found in the spoken text can be found again on the page.
 */
private class Paragraph {
    private val page = StringBuilder()
    private val spoken = StringBuilder()
    /** For each spoken character, the page characters it came from (start inclusive, end exclusive). */
    private val from = mutableListOf<Int>()
    private val to = mutableListOf<Int>()
    /** Page characters with nothing spoken for them: footnote markers. */
    private val silent = mutableListOf<Boolean>()
    val cites = LinkedHashSet<String>()

    /** Text shown and spoken alike. */
    fun text(s: String) {
        for (c in s) {
            val at = page.length
            page.append(c)
            silent += false
            when {
                c.isWhitespace() || c == '\u00A0' -> speak(' ', at, at + 1)
                c in INVISIBLE -> {} // shown as nothing, said as nothing
                else -> speak(c, at, at + 1)
            }
        }
    }

    /** Text shown as [shown] and spoken as [said]. */
    fun replaced(shown: String, said: String) {
        val at = page.length
        page.append(shown)
        repeat(shown.length) { silent += false }
        for (c in said) speak(c, at, page.length)
    }

    /** Text shown and never spoken. */
    fun marker(shown: String) {
        page.append(shown)
        repeat(shown.length) { silent += true }
    }

    private fun speak(c: Char, start: Int, end: Int) {
        spoken.append(c)
        from += start
        to += end
    }

    /** The paragraph's sentences: (page text, spoken text) pairs, with no sentence that says nothing. */
    fun sentences(limit: Int): List<Pair<String, String>> {
        // Spaces collapsed in the spoken text, each kept character keeping its place on the page
        val said = StringBuilder()
        val saidFrom = mutableListOf<Int>()
        val saidTo = mutableListOf<Int>()
        for (i in spoken.indices) {
            val c = spoken[i]
            if (c == ' ' && (said.isEmpty() || said.last() == ' ')) continue
            said.append(c)
            saidFrom += from[i]
            saidTo += to[i]
        }
        val text = said.toString()
        val out = mutableListOf<Pair<String, String>>()
        for (r in sentenceRanges(text, limit)) {
            val sentence = text.substring(r)
            if (sentence.none { it.isLetterOrDigit() }) continue
            val start = saidFrom[r.first]
            var end = saidTo[r.last]
            // A marker right after the sentence's last word or mark belongs to it ("end.¹")
            while (end < page.length && silent[end]) end++
            val shown = collapse(page.substring(start, end)).trim()
            out += (shown.ifEmpty { null } ?: sentence) to sentence
        }
        return out
    }
}

/** Characters the page shows as nothing: the soft hyphen and the zero-width ones. */
private const val INVISIBLE = "\u00AD\u200B\u200C\u200D\u2060\uFEFF"

private val SPACES = Regex("[\\s\u00A0]+")

/** Runs of spaces (the no-break space too) as one space, as the page shows them and find matches them. */
internal fun collapse(s: String): String = s.replace(SPACES, " ")
