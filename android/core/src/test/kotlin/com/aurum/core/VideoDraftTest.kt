package com.aurum.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class VideoDraftTest {
    private fun photo(name: String) = Clip.photo(SourceAsset(name, PixelSize(1200, 1500)))

    @Test fun cleanupNeedsEveryRemainingDraft() {
        val a = VideoDraft(VideoProject(clips = listOf(photo("a"), photo("shared"))))
        val b = VideoDraft(VideoProject(clips = listOf(photo("shared"), photo("b"))))
        assertNull(VideoDraft.mediaInUse(listOf(a, null, b)))
        assertNull(VideoDraft.mediaInUse(listOf(null)))
        assertEquals(setOf("a", "shared", "b"), VideoDraft.mediaInUse(listOf(a, b)))
        assertEquals(emptySet<String>(), VideoDraft.mediaInUse(emptyList()))
    }

    @Test fun reopensExactlyAsLeft() {
        val clips = listOf(photo("a"), photo("b").copy(transitionIn = Transition.Slide(0.4), speed = 1.5))
        val project = VideoProject(
            clips = clips,
            operations = listOf(EditOperation(kind = OperationKind.Look(LookApplication.of("linen", 0.6)))),
            aspect = AspectPreset.square,
            layers = listOf(TimedLayer.of(Overlay(content = OverlayContent.Text(TextOverlay(text = "Işık"))), 0.5, 2.0)),
            music = MusicSelection(MusicSource.Imported("song.m4a"), "song", beats = BeatGrid(96.0)),
            intro = BookendEffect("curtain", 1.5, "İzmir"),
            templateID = "t",
        )
        val draft = VideoDraft(project, playhead = 2.25, selectedClipID = clips[1].id)
        assertEquals(draft, VideoDraft.decode(draft.encoded()))
    }

    @Test fun missingMediaIsLeftOut() {
        val clips = listOf(photo("a"), photo("b").copy(transitionIn = Transition.Dissolve(0.5)), photo("a"))
        val draft = VideoDraft(VideoProject(clips = clips), selectedClipID = clips[0].id)
        assertEquals(setOf("a", "b"), draft.mediaIdentifiers)
        val left = draft.without(setOf("a"))
        assertEquals(listOf(clips[1].id), left.project.clips.map { it.id })
        assertEquals(Transition.Cut, left.project.clips[0].transitionIn)
        assertNull(left.selectedClipID)
        assertSame(draft, draft.without(emptySet()))
    }
}
