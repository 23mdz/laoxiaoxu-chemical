package com.chemical.chemistry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V10.8/17.8: the exact player-facing wording of a data error. */
class DataErrorNoticeTest
{
    @Test
    void playerTextNamesTheSourceTheDetailAndAsksForAReport()
    {
        assertEquals("数据错误：reactions/broken.json — missing 'reactions' array。"
                        + "请报告（please report）",
                DataErrorNotice.playerText("reactions/broken.json", "missing 'reactions' array"));
    }

    @Test
    void blankPartsBecomeUnknownInsteadOfNull()
    {
        assertEquals("数据错误：unknown — unknown。请报告（please report）",
                DataErrorNotice.playerText(null, "   "));
        assertEquals("数据错误：thermo/bad.json — unknown。请报告（please report）",
                DataErrorNotice.playerText(" thermo/bad.json ", null));
    }

    @Test
    void throwableHelperExtractsTheMessage()
    {
        assertEquals(DataErrorNotice.playerText("x.json", "boom"),
                DataErrorNotice.playerTextFor("x.json", new IllegalStateException("boom")));
        assertEquals(DataErrorNotice.playerText("x.json", "IllegalStateException"),
                DataErrorNotice.playerTextFor("x.json", new IllegalStateException()));
    }

    @Test
    void reportHintIsTheEnglishLogMarker()
    {
        assertTrue(DataErrorNotice.REPORT_HINT.contains("Please report"));
        assertFalse(DataErrorNotice.REPORT_HINT.isBlank());
        assertTrue(DataErrorNotice.playerReportHint().contains("please report"));
    }
}
