package com.tanerhoca.tarayici

/** Tarama profili: kaç sayfa alınacağını ve dosyaların nasıl adlandırılacağını belirler. */
enum class Profile(
    val title: String,
    val filePrefix: String,
    /** En fazla sayfa; 0 = sınırsız. */
    val maxPages: Int,
    /** Beklenen sayfa sayısı; farklıysa kaydetmeden önce uyarılır. 0 = kontrol yok. */
    val expectedPages: Int,
    val requiresClass: Boolean
) {
    EXAM("Sınav Kâğıdı", "Sinav", 0, 2, true),
    SINGLE("Tek Sayfa Belge", "Belge", 1, 0, false),
    MULTI("Çok Sayfalı Belge", "CokSayfa", 0, 0, false),
    /** Açık kitabın iki sayfası tek çekimde alınır ve ikiye bölünür. */
    BOOK("Kitap (çift sayfa)", "Kitap", 0, 0, false);

    /** Sayfa resim dosyası eki: sınavda ön/arka, diğerlerinde s01, s02... */
    fun pageSuffix(index: Int): String = when {
        this == EXAM && index == 0 -> "on"
        this == EXAM && index == 1 -> "arka"
        else -> "s%02d".format(index + 1)
    }

    fun pageLabel(index: Int): String = when {
        this == EXAM && index == 0 -> "Ön yüz"
        this == EXAM && index == 1 -> "Arka yüz"
        else -> "Sayfa ${index + 1}"
    }
}
