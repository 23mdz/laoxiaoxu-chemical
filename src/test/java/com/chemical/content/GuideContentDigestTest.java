package com.chemical.content;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * P2b content identity for the guide hello (ADR-001 §8.3, NV-6): the digest
 * must be stable for identical content and change when any page/line/version
 * changes, so the client refuses to map stored progress onto different pages.
 */
class GuideContentDigestTest
{
    private static ContentPackGuide guide(int version, String... lines)
    {
        return new ContentPackGuide("guide_a", version, "chemical.guide.guide_a.title",
                List.of(new ContentPackGuide.Chapter("chemical.guide.guide_a.chapter",
                        List.of(new ContentPackGuide.Page("chemical.guide.guide_a.page",
                                List.of(lines))))));
    }

    @Test
    void digestIsStableForIdenticalContent()
    {
        ContentPackGuide first = guide(1, "line.one", "line.two");
        ContentPackGuide second = guide(1, "line.one", "line.two");
        assertEquals(first.contentDigest(), second.contentDigest());
        assertEquals(first.totalPages(), second.totalPages());
    }

    @Test
    void digestChangesWithVersionLinesAndPages()
    {
        long base = guide(1, "line.one").contentDigest();
        assertNotEquals(base, guide(2, "line.one").contentDigest(),
                "a guide version bump must produce a new content identity");
        assertNotEquals(base, guide(1, "line.two").contentDigest(),
                "changed page text must produce a new content identity");
        ContentPackGuide twoPages = new ContentPackGuide("guide_a", 1,
                "chemical.guide.guide_a.title",
                List.of(new ContentPackGuide.Chapter("chemical.guide.guide_a.chapter",
                        List.of(new ContentPackGuide.Page("chemical.guide.guide_a.page",
                                        List.of("line.one")),
                                new ContentPackGuide.Page("chemical.guide.guide_a.page2",
                                        List.of("line.two"))))));
        assertNotEquals(base, twoPages.contentDigest(),
                "an added page must produce a new content identity");
        assertEquals(2, twoPages.totalPages());
    }

    @Test
    void totalPagesSumsAllChapters()
    {
        ContentPackGuide guide = new ContentPackGuide("guide_a", 1,
                "chemical.guide.guide_a.title",
                List.of(new ContentPackGuide.Chapter("chemical.guide.c1",
                                List.of(new ContentPackGuide.Page("p1", List.of("l1")),
                                        new ContentPackGuide.Page("p2", List.of("l2")))),
                        new ContentPackGuide.Chapter("chemical.guide.c2",
                                List.of(new ContentPackGuide.Page("p3", List.of("l3"))))));
        assertEquals(3, guide.totalPages());
    }
}
