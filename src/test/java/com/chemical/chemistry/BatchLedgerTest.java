package com.chemical.chemistry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchLedgerTest
{
    @Test
    void emptyLedger()
    {
        BatchLedger ledger = new BatchLedger();
        assertEquals(0, ledger.size());
        assertNull(ledger.last());
        assertTrue(ledger.allBalanced(1e-6));
        assertEquals(0, ledger.droppedCount());
    }

    @Test
    void addRecordsFields()
    {
        BatchLedger ledger = new BatchLedger();
        ledger.add("esterification", 100L, 200L, 100.0, 99.5, 0.5);
        BatchLedger.Batch batch = ledger.last();
        assertNotNull(batch);
        assertEquals("esterification", batch.reactionId());
        assertEquals(100L, batch.startTick());
        assertEquals(200L, batch.endTick());
        assertEquals(100.0, batch.inputMass());
        assertEquals(99.5, batch.outputMass());
        assertEquals(0.5, batch.visibleSink());
    }

    @Test
    void unaccountedIsNeverClamped()
    {
        BatchLedger.Batch batch = new BatchLedger.Batch("r", 0, 1, 100.0, 90.0, 0.0);
        assertEquals(10.0, batch.unaccounted(), 1e-9);
        assertFalse(batch.balanced(1e-6));
    }

    @Test
    void balancedWithinTolerance()
    {
        BatchLedger.Batch batch = new BatchLedger.Batch("r", 0, 1, 100.0, 99.0, 1.0);
        assertTrue(batch.balanced(1e-6));
        assertTrue(batch.balanced(1e-3));
    }

    @Test
    void visibleSinkAccountsForMass()
    {
        BatchLedger ledger = new BatchLedger();
        ledger.add("r", 0, 1, 100.0, 96.0, 4.0);
        assertEquals(4.0, ledger.visibleSinkMass(), 1e-9);
        assertTrue(ledger.allBalanced(1e-6));
    }

    @Test
    void capacityDropsOldestAndCounts()
    {
        BatchLedger ledger = new BatchLedger(2);
        ledger.add("a", 0, 1, 1, 1, 0);
        ledger.add("b", 1, 2, 2, 2, 0);
        ledger.add("c", 2, 3, 3, 3, 0);
        assertEquals(2, ledger.size());
        assertEquals(1, ledger.droppedCount());
        assertEquals("b", ledger.entries().get(0).reactionId());
        assertEquals("c", ledger.last().reactionId());
    }

    @Test
    void nbtRoundTrip()
    {
        BatchLedger ledger = new BatchLedger(4);
        ledger.add("a", 10L, 20L, 50.0, 49.9, 0.1);
        ledger.add("b", 30L, 40L, 10.0, 9.0, 0.0);
        BatchLedger copy = BatchLedger.fromNbt(ledger.serialize());
        assertEquals(2, copy.size());
        assertEquals(0, copy.droppedCount());
        assertEquals("a", copy.entries().get(0).reactionId());
        assertEquals(50.0, copy.entries().get(0).inputMass());
        assertEquals(0.1, copy.entries().get(0).visibleSink());
        assertEquals("b", copy.last().reactionId());
    }

    @Test
    void nullReactionBecomesEmpty()
    {
        BatchLedger.Batch batch = new BatchLedger.Batch(null, 0, 1, 0, 0, 0);
        assertEquals("", batch.reactionId());
    }

    @Test
    void clearResetsEverything()
    {
        BatchLedger ledger = new BatchLedger(1);
        ledger.add("a", 0, 1, 1, 1, 0);
        ledger.add("b", 1, 2, 2, 2, 0);
        ledger.clear();
        assertEquals(0, ledger.size());
        assertEquals(0, ledger.droppedCount());
        assertEquals(0.0, ledger.visibleSinkMass());
        assertNull(ledger.last());
    }

    @Test
    void allBalancedDetectsOneBadBatch()
    {
        BatchLedger ledger = new BatchLedger();
        ledger.add("good", 0, 1, 10.0, 10.0, 0.0);
        ledger.add("bad", 1, 2, 10.0, 9.0, 0.0);
        assertFalse(ledger.allBalanced(1e-6));
        assertTrue(ledger.entries().get(0).balanced(1e-6));
    }

    @Test
    void describeContainsKeyNumbers()
    {
        BatchLedger.Batch batch = new BatchLedger.Batch("r", 1, 2, 10.0, 9.5, 0.5);
        String text = batch.describe();
        assertTrue(text.contains("r"));
        assertTrue(text.contains("in=10.000g"));
        assertTrue(text.contains("out=9.500g"));
        assertTrue(text.contains("unaccounted=0.000000g"));
    }
}
