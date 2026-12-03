package com.example.android_project.ui.item

import java.net.URI

/**
 * 스캔한 QR에 무엇이 들어 있는지 가린다.
 *  - GS25 상품 QR(hpimg.gsretail.com 주소)          → Gs25 (서버의 QR 상품명 조회)
 *  - 숫자만 있는 QR, GS1 표준 QR(주소 안의 /01/상품번호) → Barcode (서버의 바코드 상품명 조회)
 *  - 그 밖의 QR(가게 홈페이지, 이벤트 주소 등)          → Unsupported (상품 정보가 없으니 바코드를 계속 찾는다)
 */
sealed class QrContent {
    data class Gs25(val url: String) : QrContent()
    data class Barcode(val code: String) : QrContent()
    object Unsupported : QrContent()

    companion object {
        private val GS25_HOSTS = setOf("hpimg.gsretail.com")
        private val DIGITS = Regex("^\\d{8,14}$")
        // GS1 Digital Link: https://아무주소/01/08801234567890[/...] 또는 ...?gtin=...
        private val GS1_PATH = Regex("/01/(\\d{8,14})(?:[/?#]|$)")
        private val GTIN_QUERY = Regex("[?&]gtin=(\\d{8,14})(?:&|$)", RegexOption.IGNORE_CASE)

        fun parse(raw: String?): QrContent {
            val text = raw?.trim().orEmpty()
            if (text.isEmpty()) return Unsupported
            if (DIGITS.matches(text)) return Barcode(normalizeGtin(text))

            val uri = runCatching { URI(text) }.getOrNull() ?: return Unsupported
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return Unsupported
            val host = uri.host?.lowercase() ?: return Unsupported

            if (host in GS25_HOSTS && uri.userInfo == null) {
                // http 로 된 QR도 있어서 https 로 바꿔 보낸다. (서버는 https 만 접속한다)
                return Gs25(if (scheme == "http") "https" + text.substring(text.indexOf("://")) else text)
            }

            GS1_PATH.find(uri.rawPath.orEmpty())?.let { return Barcode(normalizeGtin(it.groupValues[1])) }
            GTIN_QUERY.find("?" + uri.rawQuery.orEmpty())?.let { return Barcode(normalizeGtin(it.groupValues[1])) }
            return Unsupported
        }

        /** GTIN-14 앞의 0을 떼어 우리가 쓰는 EAN-13(또는 8자리) 바코드로 맞춘다. */
        fun normalizeGtin(code: String): String {
            var c = code
            while (c.length > 13 && c.startsWith("0")) c = c.substring(1)
            return c
        }
    }
}
