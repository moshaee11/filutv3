package com.fruitpro.test.capture
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
class ReceiptTextParserTest {
 private val wechat="com.tencent.mm"
 @Test fun payAssistantScreenshot(){ val t="""12月09日 14:28
收款金额
¥ 60.00
汇总 今日第5笔收款，共计 ¥845.00
说明 已存入店长开心砂糖橘的零钱"""; val r=ReceiptTextParser.parse(wechat,t); assertNotNull(r); assertEquals("收款金额",r!!.marker); assertEquals(BigDecimal("60.00"),r.amount); assertEquals("12月09日14:28",r.receiptTime) }
 @Test fun personalTransferReceivedScreenshot(){ val t="""你已收款，资金已存入零钱
¥ 1.00
转账时间 2026年12月09日 16:34:53
收款时间 2026年12月09日 16:35:00"""; val r=ReceiptTextParser.parse(wechat,t); assertNotNull(r); assertEquals(BigDecimal("1.00"),r!!.amount); assertTrue(r.marker=="你已收款"||r.marker=="资金已存入零钱"); assertTrue(r.receiptTime?.contains("16:34:53") == true || r.receiptTime?.contains("16:35:00") == true) }
 @Test fun parsesYuanSuffix(){ assertEquals(BigDecimal("128.50"),ReceiptTextParser.findAmount("收款成功 128.50元")) }
 @Test fun rejectsOutgoingTransfer(){ assertNull(ReceiptTextParser.parse(wechat,"向好友转账 ¥60.00 转账成功")) }
 @Test fun rejectsOtherAppsAndZeroAmount(){ assertNull(ReceiptTextParser.parse("com.android.settings","收款成功 ¥10.00")); assertNull(ReceiptTextParser.parse(wechat,"收款成功 ¥0.00")) }
 @Test fun equalAmountsAtDifferentTimesAreDistinct(){ val a=ReceiptTextParser.parse(wechat,"收款成功 ¥60.00 收款时间 2026年12月09日 14:28:00")!!; val b=ReceiptTextParser.parse(wechat,"收款成功 ¥60.00 收款时间 2026年12月09日 15:03:00")!!; assertNotEquals(ReceiptTextParser.fingerprint(wechat,a),ReceiptTextParser.fingerprint(wechat,b)) }
 @Test fun sameTransactionIdIsDuplicate(){ val a=ReceiptTextParser.parse(wechat,"收款成功 ¥60.00 交易单号 ABCDEFGH123456")!!; val b=ReceiptTextParser.parse(wechat,"收款成功 ¥60.00 交易单号 ABCDEFGH123456")!!; assertEquals(ReceiptTextParser.fingerprint(wechat,a),ReceiptTextParser.fingerprint(wechat,b)) }
 @Test fun supportedEventTypes(){ listOf(16,32,2048,4096).forEach{assertTrue(ReceiptTextParser.isSupportedEventType(it))}; assertFalse(ReceiptTextParser.isSupportedEventType(1)); assertFalse(ReceiptTextParser.isSupportedEventType(8)) }
}