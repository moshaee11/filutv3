package com.fruitpro.test.capture
import java.math.BigDecimal
data class ReceiptParseResult(val marker:String,val amount:BigDecimal,val transactionId:String?,val receiptTime:String?)
object ReceiptTextParser {
 val allowedPackages=setOf("com.tencent.mm","com.eg.android.AlipayGphone")
 private val markers=listOf("收款成功","收款到账","收款到账通知","收款金额","收到转账","你收到了","你已收款","已收款","资金已存入零钱","到账金额")
 private val amountRegex=Regex("(?:¥|￥|CNY|RMB)\\s*([0-9,]+(?:\\.[0-9]{1,2})?)|([0-9,]+(?:\\.[0-9]{1,2})?)\\s*元")
 private val txRegex=Regex("(?:交易单号|交易号|流水号)\\s*[:：]?\\s*([A-Za-z0-9-]{8,})")
 private val timeRegex=Regex("(?:转账时间|收款时间|交易时间)?\\s*(20[0-9]{2}年)?[0-9]{1,2}月[0-9]{1,2}日\\s*[0-9]{1,2}:[0-9]{2}(?::[0-9]{2})?")
 fun isAllowedPackage(p:String?)=p != null && p in allowedPackages
 fun isSupportedEventType(t:Int)=t in setOf(16,32,2048,4096)
 fun findMarker(t:String)=markers.firstOrNull{t.contains(it)}
 fun findAmount(t:String):BigDecimal? { val m=amountRegex.find(t)?:return null; return m.groupValues[1].ifBlank{m.groupValues[2]}.replace(",","").toBigDecimalOrNull() }
 fun parse(p:String?,t:String):ReceiptParseResult? { if(!isAllowedPackage(p))return null; val marker=findMarker(t)?:return null; val amount=findAmount(t)?:return null; if(amount<=BigDecimal.ZERO)return null; return ReceiptParseResult(marker,amount,txRegex.find(t)?.groupValues?.get(1),timeRegex.find(t)?.value?.replace(Regex("\\s+"),"")) }
 fun fingerprint(p:String,r:ReceiptParseResult):String=when { !r.transactionId.isNullOrBlank()->"$p|${r.transactionId}"; !r.receiptTime.isNullOrBlank()->"$p|${r.marker}|${r.amount.stripTrailingZeros().toPlainString()}|${r.receiptTime}"; else->"$p|${r.marker}|${r.amount.stripTrailingZeros().toPlainString()}" }
 fun debounceWindowMs(r:ReceiptParseResult)=if(r.receiptTime.isNullOrBlank()&&r.transactionId.isNullOrBlank())2500L else 30000L
}