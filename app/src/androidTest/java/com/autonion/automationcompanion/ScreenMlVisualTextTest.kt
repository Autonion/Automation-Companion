package com.autonion.automationcompanion

import android.graphics.Rect
import android.graphics.RectF
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autonion.automationcompanion.features.screen_understanding_ml.core.*
import com.autonion.automationcompanion.features.screen_understanding_ml.model.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScreenMlVisualTextTest {
    private val hint = "Search Google or type URL"
    private val lens = "Search with your camera using Google Lens"
    private val savedText = "$hint $lens"
    private val bar = UIElement("bar", "button", 0.8f,
        RectF(60.36515f, 501.81448f, 1032.2452f, 695.04865f))
    private val textNodes get() = listOf(
        CapturedTextNode(hint, 90f, 550f, 800f, 650f),
        // The icon starts higher than the hint. Top/left sorting would change saved text.
        CapturedTextNode(lens, 900f, 530f, 1000f, 630f)
    )

    @Test fun compositeAccessibilityCardReplaysAtItsLiveBoundsWithOrWithoutVisualOverlap() {
        val title = "Mountain trail 12 opens for the winter"
        fun page(top: Float, age: String, heading: String = title): AccessibilityAugmenter.Snapshot {
            val card = UIElement("group", "button", .85f, RectF(20f,top,1000f,top+400f), source="accessibility")
            return AccessibilityAugmenter.Snapshot(listOf(card), listOf(
                CapturedTextNode(heading, 50f,top+32,970f,top+130),
                CapturedTextNode("Daily Gazette", 50f,top+200,400f,top+256),
                CapturedTextNode(age, 500f,top+200,640f,top+256),
                CapturedTextNode("Next story", 50f,top+430,970f,top+580)
            ))
        }
        val saved = page(800f,"4h").merge(emptyList()).single()
        assertEquals("$title Daily Gazette 4h", saved.text)
        val live = page(260f,"4h")
        assertEquals(saved.text, live.merge(emptyList()).single().text)
        assertEquals(260f, live.matches(saved).single().bounds.top, 0f)
        val visual = bar.copy(bounds = live.elements.single().bounds, source = "yolo")
        assertEquals(saved.text, live.merge(listOf(visual)).single().text)
        assertEquals(260f, page(260f,"5h").matches(saved).single().bounds.top, 0f)
        assertTrue(page(800f,"5h",title.replace("12","13")).matches(saved).isEmpty())
        assertTrue(live.copy(text=live.text.drop(1)).matches(saved).isEmpty())
        assertTrue(live.matches(saved.copy(label="input")).isEmpty())
        val second = page(1050f,"4h")
        val duplicate = AccessibilityAugmenter.Snapshot(live.elements + second.elements, live.text + second.text)
        assertNull(duplicate.matches(saved).singleOrNull())
    }

    @Test fun savedSearchBarAnchorMatchesJoinedLiveTextThroughHybridMatcher() {
        val snapshot = textNodes.map { it.textElement() }
        val captured = OcrMatching.enrichWithText(listOf(bar), snapshot).single()
        assertEquals(savedText, captured.text)
        // The old best-overlap enrichment supplied only this hint and failed the gate.
        assertFalse(HybridElementMatcher.isTextMatching(hint, savedText))

        val live = AccessibilityAugmenter.enrichWithAccessibilityText(listOf(bar), snapshot).single()
        assertEquals(savedText, live.text)
        val match = match(live, savedText)
        assertNotNull(match)
        assertEquals(bar.id, match!!.element.id)
        assertEquals(bar.bounds, match.element.bounds)
        assertEquals(bar.confidence, match.element.confidence, 0f)
        assertEquals("yolo", match.source)
    }

    @Test fun partialCompositeTextStillCannotMatchSavedAnchor() {
        val live = AccessibilityAugmenter.enrichWithAccessibilityText(
            listOf(bar), textNodes.take(1).map { it.textElement() }).single()
        assertEquals(hint, live.text)
        assertNull(match(live, savedText))
    }

    @Test fun smallContainedLabelWorksEvenWhenIoUIsBelowOldThreshold() {
        val label = UIElement("label", "Text", 1f, RectF(490f, 590f, 520f, 610f), "Go")
        val live = AccessibilityAugmenter.enrichWithAccessibilityText(listOf(bar), listOf(label)).single()
        assertEquals("Go", live.text)
        assertNotNull(match(live, "Go"))
    }

    @Test fun adjacentAndInvalidTextDoesNotPolluteTheSelectedElement() {
        val button = UIElement("button", "button", 1f, RectF(0f, 0f, 100f, 100f))
        val nodes = listOf(
            UIElement("inside", "Text", 1f, RectF(10f, 20f, 50f, 50f), "Allow"),
            UIElement("adjacent", "Text", 1f, RectF(101f, 20f, 190f, 50f), "Don't allow"),
            UIElement("sliver", "Text", 1f, RectF(95f, 20f, 150f, 50f), "Cancel"),
            UIElement("empty", "Text", 1f, RectF(20f, 20f, 20f, 30f), "Invalid")
        )
        val live = AccessibilityAugmenter.enrichWithAccessibilityText(listOf(button), nodes).single()
        assertEquals("Allow", live.text)
        assertFalse(HybridElementMatcher.isTextMatching(live.text, "Don't allow"))
        assertFalse(HybridElementMatcher.isTextMatching("Don't allow", "Allow"))
    }

    @Test fun existingElementTextAndTextlessIconsArePreserved() {
        val named = bar.copy(text = "Existing name", source = "accessibility")
        assertSame(named, AccessibilityAugmenter.enrichWithAccessibilityText(
            listOf(named), textNodes.map { it.textElement() }).single())
        assertSame(bar, AccessibilityAugmenter.enrichWithAccessibilityText(listOf(bar), emptyList()).single())
    }

    @Test fun ocrAndAccessibilityUseTheSameContainmentAndSourceOrder() {
        val ocr = OcrResult(savedText, textNodes.map { node ->
            val bounds = node.textElement().bounds
            OcrBlock(node.text, bounds, listOf(OcrLine(node.text, bounds, 1f)), 1f)
        })
        assertEquals(savedText, OcrMatching.enrich(listOf(bar), ocr).single().text)
        assertEquals(savedText, AccessibilityAugmenter.enrichWithAccessibilityText(
            listOf(bar), textNodes.map { it.textElement() }).single().text)
    }

    @Suppress("DEPRECATION")
    @Test fun descriptionOnNonInteractiveSmallContainerRemainsAvailableToBothPaths() {
        // Interactive-element collection excludes ViewGroups and nodes smaller than 10px.
        // The editor has always used the full text traversal, so playback must do so too.
        val node = AccessibilityNodeInfo.obtain().apply {
            className = "android.view.ViewGroup"
            contentDescription = lens
            isVisibleToUser = true
            setBoundsInScreen(Rect(900, 550, 909, 559))
        }
        try {
            val collected = AccessibilityAugmenter.textNodesFrom(node)
            assertEquals(listOf(lens), collected.map { it.text })
            assertEquals(lens, AccessibilityAugmenter.enrichWithAccessibilityText(
                listOf(bar), collected.map { it.textElement() }).single().text)
        } finally { node.recycle() }
    }

    @Test fun webContainersDoNotSwallowNestedLinksOrPasswordFields() {
        @Suppress("DEPRECATION")
        val node = AccessibilityNodeInfo.obtain().apply {
            className = "android.webkit.WebView"
            isVisibleToUser = true
            isScrollable = true
            isFocusable = true
            contentDescription = "Page"
            setBoundsInScreen(Rect(0, 0, 1080, 2100))
        }
        assertTrue(AccessibilityAugmenter.snapshotFrom(node).elements.isEmpty())
        node.className = "android.view.ViewGroup"
        node.isScrollable = false
        node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
        node.contentDescription = "Article link"
        assertEquals("Article link", AccessibilityAugmenter.snapshotFrom(node).elements.single().text)
        node.isPassword = true
        val hidden = AccessibilityAugmenter.snapshotFrom(node)
        assertTrue(hidden.text.isEmpty() && hidden.elements.isEmpty())
    }

    @Test fun pageSizedRegionLeavesArticleTextSelectableWithoutDuplicatingToolbar() {
        val page = bar.copy(bounds = RectF(0f, 0f, 1080f, 2400f))
        val title = CapturedTextNode("Article title", 72f, 800f, 816f, 904f)
            .textElement().copy(source = "ocr")
        val augmented = OcrMatching.withUncoveredLines(listOf(page, bar),
            listOf(textNodes.first().textElement(), title), 2400)
        assertEquals(listOf(page, bar, title), augmented)
    }

    private fun match(live: UIElement, text: String) = HybridElementMatcher.findBestMatch(
        anchorLabel = bar.label, anchorBounds = bar.bounds, anchorText = text,
        yoloCandidates = listOf(live), normalizedAnchor = null,
        currentScreenWidth = 1080f, currentScreenHeight = 2340f
    )
}
