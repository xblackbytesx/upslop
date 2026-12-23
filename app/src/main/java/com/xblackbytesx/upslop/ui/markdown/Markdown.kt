// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.xblackbytesx.upslop.ui.theme.CodeStyle
import com.xblackbytesx.upslop.ui.theme.Palette
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.Up
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text as MdText
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser
import com.xblackbytesx.upslop.reddit.InlineMedia

/**
 * Reddit Markdown, drawn natively (decision 19). Parsed with commonmark
 * (GFM tables and strikethrough) plus Reddit's own spoilers (`>!x!<`) and
 * superscript (`^x`), off the main thread, into a small block tree that
 * screens keep. Never rendered as HTML, never in a WebView; raw HTML shows
 * as text. Pictures and gifs Reddit hosts for the text (decision 22) are
 * drawn as their own blocks, emotes in the line; other images stay links.
 * Reddit links open inside UpSlop.
 */
@Immutable
sealed interface MdBlock {
    data class Para(val inlines: List<Inline>) : MdBlock
    data class Head(val level: Int, val inlines: List<Inline>) : MdBlock
    data class CodeBlock(val code: String) : MdBlock
    data class Quote(val blocks: List<MdBlock>) : MdBlock
    data class ListBlock(val ordered: Boolean, val start: Int, val items: List<List<MdBlock>>) : MdBlock
    data class Table(val rows: List<List<List<Inline>>>) : MdBlock
    data object Rule : MdBlock
    /** A picture or gif Reddit hosts for this text (decision 22). */
    data class Picture(val media: InlineMedia) : MdBlock
}

@Immutable
sealed interface Inline {
    data class Text(val text: String) : Inline
    data class Styled(val style: Style, val children: List<Inline>) : Inline
    data class Code(val text: String) : Inline
    data class Link(val url: String, val children: List<Inline>) : Inline
    data class Spoiler(val text: String) : Inline
    data class Super(val text: String) : Inline
    data object Break : Inline
    /** A subreddit emote, drawn at text size. */
    data class Emote(val media: InlineMedia) : Inline
    /** Hosted media inside a heading, table or link, where no block fits: a tappable label. */
    data class Media(val media: InlineMedia) : Inline

    enum class Style { EMPHASIS, STRONG, STRIKE }
}

object MarkdownParser {
    private const val MAX_NESTING = 30

    private val parser: Parser = Parser.builder()
        .extensions(listOf(StrikethroughExtension.create(), TablesExtension.create()))
        // Anyone can post a thousand ">" in a row; walked and drawn level by level, that would overflow the stack.
        .maxOpenBlockParsers(MAX_NESTING)
        .maxInlineNesting(MAX_NESTING)
        .build()

    // Spoilers would read as block quotes (">!"), so they are swapped for
    // private-use markers before parsing and turned back into spoilers after.
    private const val SPOILER_OPEN = ''
    private const val SPOILER_CLOSE = ''
    private val spoiler = Regex(""">!(.+?)!<""", RegexOption.DOT_MATCHES_ALL)
    /** Reddit's mentions: u/name (3 to 20 characters) and r/name, not inside a word or a path. */
    private val mention = Regex("""(?<![A-Za-z0-9_/])/?(u|r)/([A-Za-z0-9_-]{2,21})(?![A-Za-z0-9_/-])""")

    private val superscript = Regex("""\^\(([^)]+)\)|\^([^\s^]+)""")

    // Reddit writes an uploaded picture as a bare preview.redd.it link to
    // its media id; one standing on its own (not inside a link) becomes the
    // picture itself when the id is in the media map.
    private val hostedLink = Regex("""(?<![(<\[/])https://(?:preview|i)\.redd\.it/([A-Za-z0-9_-]+)\.(?:jpe?g|png|gif|webp)(?:\?[^\s)\]>]*)?""")

    /** The media id a preview.redd.it / i.redd.it link points at, if it is one. */
    fun mediaId(url: String): String? =
        hostedLink.matchEntire(url)?.groupValues?.get(1)

    fun parse(text: String, media: Map<String, InlineMedia> = emptyMap()): List<MdBlock> {
        var prepared = text.replace(spoiler) { "$SPOILER_OPEN${it.groupValues[1].replace('\n', ' ')}$SPOILER_CLOSE" }
        if (media.isNotEmpty()) {
            prepared = prepared.replace(hostedLink) { m -> if (m.groupValues[1] in media) "![img](${m.groupValues[1]})" else m.value }
        }
        return Walker(media).blocks(parser.parse(prepared))
    }

    private class Walker(private val media: Map<String, InlineMedia>) {
        fun blocks(parent: Node): List<MdBlock> = children(parent).flatMap(::block)

        private fun block(n: Node): List<MdBlock> = when (n) {
            is Paragraph -> splitPictures(inlines(n))
            else -> listOfNotNull(single(n))
        }

        /** A paragraph with pictures in it: text before, the picture, text after. */
        private fun splitPictures(inlines: List<Inline>): List<MdBlock> {
            if (inlines.none { it is Inline.Media }) return listOf(MdBlock.Para(inlines))
            val out = ArrayList<MdBlock>()
            var run = ArrayList<Inline>()
            fun flush() {
                if (run.any { !(it is Inline.Text && it.text.isBlank()) && it !is Inline.Break }) out += MdBlock.Para(trim(run))
                run = ArrayList()
            }
            for (i in inlines) {
                if (i is Inline.Media) {
                    flush()
                    out += MdBlock.Picture(i.media)
                } else {
                    run += i
                }
            }
            flush()
            return out
        }

        private fun trim(run: List<Inline>): List<Inline> =
            run.dropWhile { it is Inline.Break || it is Inline.Text && it.text.isBlank() }
                .dropLastWhile { it is Inline.Break || it is Inline.Text && it.text.isBlank() }

        private fun single(n: Node): MdBlock? = when (n) {
            is Heading -> MdBlock.Head(n.level, inlines(n))
            is FencedCodeBlock -> MdBlock.CodeBlock(n.literal.trimEnd('\n'))
            is IndentedCodeBlock -> MdBlock.CodeBlock(n.literal.trimEnd('\n'))
            is BlockQuote -> MdBlock.Quote(blocks(n))
            is BulletList -> MdBlock.ListBlock(false, 1, children(n).filterIsInstance<ListItem>().map(::blocks))
            is OrderedList -> MdBlock.ListBlock(true, n.markerStartNumber ?: 1, children(n).filterIsInstance<ListItem>().map(::blocks))
            is ThematicBreak -> MdBlock.Rule
            is HtmlBlock -> MdBlock.Para(listOf(Inline.Text(n.literal.trimEnd('\n'))))
            is TableBlock -> MdBlock.Table(
                children(n).flatMap { section -> children(section) }.filterIsInstance<TableRow>()
                    .map { row -> children(row).filterIsInstance<TableCell>().map(::inlines) },
            )
            else -> null
        }

        private fun inlines(parent: Node): List<Inline> = children(parent).flatMap(::inline)

        private fun inline(n: Node): List<Inline> = when (n) {
            is MdText -> text(n.literal)
            is Code -> listOf(Inline.Code(n.literal))
            is Emphasis -> listOf(Inline.Styled(Inline.Style.EMPHASIS, inlines(n)))
            is StrongEmphasis -> listOf(Inline.Styled(Inline.Style.STRONG, inlines(n)))
            is Strikethrough -> listOf(Inline.Styled(Inline.Style.STRIKE, inlines(n)))
            is Link -> hosted(n.destination)?.takeIf { !it.emote }?.let { listOf(Inline.Media(it)) }
                // A mention inside a link's text stays part of that link.
                ?: listOf(Inline.Link(n.destination, inlines(n).flatMap { if (it is Inline.Link) it.children else listOf(it) }))
            is Image -> hosted(n.destination)?.let { listOf(if (it.emote) Inline.Emote(it) else Inline.Media(it)) }
                ?: listOf(Inline.Link(n.destination, listOf(Inline.Text(plain(n).ifBlank { "image" }))))
            is SoftLineBreak -> listOf(Inline.Text(" "))
            is HardLineBreak -> listOf(Inline.Break)
            is HtmlInline -> listOf(Inline.Text(n.literal))
            else -> emptyList()
        }

        /** Splits plain text into text, spoilers and superscript. */
        private fun text(s: String): List<Inline> {
            if (s.indexOf(SPOILER_OPEN) < 0 && s.indexOf('^') < 0) return ArrayList<Inline>().also { mentions(s, it) }
            val out = ArrayList<Inline>()
            var i = 0
            while (i < s.length) {
                val open = s.indexOf(SPOILER_OPEN, i)
                val chunkEnd = if (open < 0) s.length else open
                supers(s.substring(i, chunkEnd), out)
                if (open < 0) break
                val close = s.indexOf(SPOILER_CLOSE, open + 1).let { if (it < 0) s.length else it }
                out += Inline.Spoiler(s.substring(open + 1, close))
                i = close + 1
            }
            return out
        }

        private fun supers(s: String, out: MutableList<Inline>) {
            var last = 0
            superscript.findAll(s).forEach { m ->
                if (m.range.first > last) mentions(s.substring(last, m.range.first), out)
                out += Inline.Super(m.groupValues[1].ifEmpty { m.groupValues[2] })
                last = m.range.last + 1
            }
            if (last < s.length) mentions(s.substring(last), out)
        }

        /** u/name and r/name in plain text become links, as on Reddit (decision 35). */
        private fun mentions(s: String, out: MutableList<Inline>) {
            if (s.indexOf("u/") < 0 && s.indexOf("r/") < 0) {
                out += Inline.Text(s)
                return
            }
            var last = 0
            mention.findAll(s).forEach { m ->
                if (m.range.first > last) out += Inline.Text(s.substring(last, m.range.first))
                out += Inline.Link("/${m.groupValues[1]}/${m.groupValues[2]}", listOf(Inline.Text(m.value)))
                last = m.range.last + 1
            }
            if (last < s.length) out += Inline.Text(s.substring(last))
        }

        private fun plain(n: Node): String = buildString {
            children(n).forEach { c -> if (c is MdText) append(c.literal) else append(plain(c)) }
        }

        /** `![gif](id)` names the media id itself; a link names it by its preview.redd.it url. */
        private fun hosted(destination: String): InlineMedia? =
            media[destination] ?: mediaId(destination)?.let { media[it] }
    }

    private fun children(n: Node): List<Node> {
        val out = ArrayList<Node>()
        var c = n.firstChild
        while (c != null) {
            out += c
            c = c.next
        }
        return out
    }
}

/** Opens links; provided by the screens that show Markdown. */
fun interface LinkHandler {
    fun open(url: String)
}

val LocalLinkHandler = staticCompositionLocalOf { LinkHandler { } }

/** Draws parsed [blocks]. Parse in the ViewModel, not here, so rows have their height on first layout. */
@Composable
fun Markdown(blocks: List<MdBlock>, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyMedium) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { Block(it, style) }
    }
}

@Composable
private fun Block(block: MdBlock, style: TextStyle, color: Color = Up.palette.ink) {
    val p = Up.palette
    val links = LocalLinkHandler.current
    // Spoilers in this block that were tapped open.
    val revealed = remember(block) { mutableStateSetOf<Int>() }
    val host = LocalInlineMedia.current
    fun text(inlines: List<Inline>) = annotate(inlines, p, links, revealed, host)
    when (block) {
        is MdBlock.Para -> Text(text(block.inlines), style = style, color = color, inlineContent = remember(block) { emoteContent(block.inlines) })
        is MdBlock.Picture -> InlinePicture(block.media)
        is MdBlock.Head -> Text(
            text(block.inlines),
            inlineContent = remember(block) { emoteContent(block.inlines) },
            style = when (block.level) {
                1 -> MaterialTheme.typography.titleLarge
                2 -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.titleSmall
            },
            color = color,
            modifier = Modifier.padding(top = 4.dp),
        )
        is MdBlock.CodeBlock -> Box(Modifier.fillMaxWidth().clip(Shapes.chip).background(p.sunken)) {
            Text(
                block.code,
                style = CodeStyle,
                color = p.ink,
                softWrap = false,
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(12.dp),
            )
        }
        is MdBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(p.outline, Shapes.pill))
            Spacer(Modifier.width(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                block.blocks.forEach { Block(it, style, p.inkMuted) }
            }
        }
        is MdBlock.ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            block.items.forEachIndexed { i, item ->
                Row {
                    Text(
                        if (block.ordered) "${block.start + i}." else "•",
                        style = style,
                        color = p.inkMuted,
                        modifier = Modifier.widthIn(min = 20.dp),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        item.forEach { Block(it, style, color) }
                    }
                }
            }
        }
        is MdBlock.Table -> Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            Column(Modifier.clip(Shapes.chip).background(p.sunken).padding(4.dp)) {
                block.rows.forEachIndexed { r, row ->
                    Row {
                        row.forEach { cell ->
                            Text(
                                text(cell),
                                inlineContent = remember(cell) { emoteContent(cell) },
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = if (r == 0) FontWeight.SemiBold else FontWeight.Normal),
                                color = p.ink,
                                modifier = Modifier.widthIn(min = 64.dp, max = 220.dp).padding(horizontal = 8.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
        }
        MdBlock.Rule -> HorizontalDivider(color = p.outline, modifier = Modifier.padding(vertical = 4.dp))
    }
}

private fun annotate(
    inlines: List<Inline>,
    p: Palette,
    links: LinkHandler,
    revealed: MutableSet<Int>,
    host: InlineMediaHost?,
): AnnotatedString = buildAnnotatedString {
    var spoilers = 0
    fun add(list: List<Inline>) {
        list.forEach { i ->
            when (i) {
                is Inline.Text -> append(i.text)
                is Inline.Break -> append('\n')
                is Inline.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = p.sunken)) { append(" ${i.text} ") }
                is Inline.Super -> withStyle(SpanStyle(baselineShift = BaselineShift.Superscript, fontSize = 0.75.em)) { append(i.text) }
                is Inline.Styled -> withStyle(
                    when (i.style) {
                        Inline.Style.EMPHASIS -> SpanStyle(fontStyle = FontStyle.Italic)
                        Inline.Style.STRONG -> SpanStyle(fontWeight = FontWeight.Bold)
                        Inline.Style.STRIKE -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                    },
                ) { add(i.children) }
                is Inline.Link -> withLink(
                    LinkAnnotation.Clickable(
                        tag = i.url,
                        styles = TextLinkStyles(SpanStyle(color = p.link)),
                        linkInteractionListener = { links.open(i.url) },
                    ),
                ) { add(i.children) }
                is Inline.Emote -> appendInlineContent(emoteKey(i.media), ":emote:")
                is Inline.Media -> withLink(
                    LinkAnnotation.Clickable(
                        tag = "media-${i.media.id}",
                        styles = TextLinkStyles(SpanStyle(color = p.link)),
                        linkInteractionListener = { host?.open(i.media) },
                    ),
                ) { append(if (i.media.gif != null) "GIF" else "picture") }
                is Inline.Spoiler -> {
                    val n = spoilers++
                    if (n in revealed) {
                        withStyle(SpanStyle(background = p.sunken)) { append(i.text) }
                    } else {
                        // Hidden: the text in its own background color, until tapped.
                        withLink(
                            LinkAnnotation.Clickable(
                                tag = "spoiler-$n",
                                styles = TextLinkStyles(SpanStyle(color = p.inkMuted, background = p.inkMuted)),
                                linkInteractionListener = { revealed.add(n) },
                            ),
                        ) { append(i.text) }
                    }
                }
            }
        }
    }
    add(inlines)
}
