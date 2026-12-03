package com.example.android_project

import com.example.android_project.ui.item.QrContent
import org.junit.Assert.assertEquals
import org.junit.Test

class QrContentTest {

    @Test
    fun gs25QrIsKept() {
        val url = "https://hpimg.gsretail.com/medias/sys_master/images/abc.jpg?x=1"
        assertEquals(QrContent.Gs25(url), QrContent.parse(url))
    }

    @Test
    fun httpGs25QrBecomesHttps() {
        assertEquals(
            QrContent.Gs25("https://hpimg.gsretail.com/p/123"),
            QrContent.parse("http://hpimg.gsretail.com/p/123")
        )
    }

    @Test
    fun digitsOnlyQrIsBarcode() {
        assertEquals(QrContent.Barcode("8805522061018"), QrContent.parse(" 8805522061018 "))
    }

    @Test
    fun gs1DigitalLinkGivesBarcode() {
        assertEquals(QrContent.Barcode("8805522061018"), QrContent.parse("https://id.gs1.org/01/08805522061018/10/LOT1"))
        assertEquals(QrContent.Barcode("8805522061018"), QrContent.parse("https://brand.example.com/01/08805522061018"))
        assertEquals(QrContent.Barcode("8805522061018"), QrContent.parse("https://brand.example.com/p?gtin=8805522061018"))
    }

    @Test
    fun otherQrIsUnsupported() {
        assertEquals(QrContent.Unsupported, QrContent.parse("https://www.example.com/event"))
        assertEquals(QrContent.Unsupported, QrContent.parse("WIFI:S:home;T:WPA;P:secret;;"))
        assertEquals(QrContent.Unsupported, QrContent.parse("https://hpimg.gsretail.com.evil.com/x"))
        assertEquals(QrContent.Unsupported, QrContent.parse("https://user@hpimg.gsretail.com/x"))
        assertEquals(QrContent.Unsupported, QrContent.parse(""))
        assertEquals(QrContent.Unsupported, QrContent.parse(null))
    }
}
