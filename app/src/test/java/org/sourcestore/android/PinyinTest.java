package org.sourcestore.android;

import org.junit.Test;

import static org.junit.Assert.*;

public class PinyinTest {
    @Test public void matchesChineseInitialsAndRanking() {
        var wx = Pinyin.index("微信");
        var zfb = Pinyin.index("支付宝");
        var pub = Pinyin.index("深圳市腾讯计算机系统有限公司");

        assertEquals("wx", wx.initials());
        assertEquals("zfb", zfb.initials());
        assertTrue(Pinyin.matchScore(wx, pub, "com.tencent.mm", "wx") > 0);
        assertTrue(Pinyin.matchScore(zfb, pub, "com.eg.android.AlipayGphone", "zfb") > 0);
        assertTrue(Pinyin.matchScore(wx, pub, "com.tencent.mm", "微信")
                > Pinyin.matchScore(wx, pub, "com.tencent.mm", "wx"));
        assertEquals(0, Pinyin.matchScore(wx, pub, "com.tencent.mm", "taobao"));
    }

    @Test public void matchesMixedLatinAndDigits() {
        var rail = Pinyin.index("铁路12306");
        assertTrue(rail.initials().contains("tl1"));
        assertTrue(Pinyin.matchScore(rail, Pinyin.index("中国铁道"), "com.MobileTicket", "12306") > 0);
    }
}
