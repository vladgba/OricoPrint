package org.oricoprint.model

/**
 * Built-in layouts. Courier templates follow the usual structure of those carriers' 100 x 150 labels
 * (big tracking barcode, routing code, sender / recipient boxes, COD) but are not official designs:
 * check with the courier before using them for real shipments.
 */
object BuiltInTemplates {

    // --- tiny DSL ------------------------------------------------------------------------------
    private class B(val name: String, val w: Float, val h: Float) {
        val e = mutableListOf<Element>(); val f = mutableListOf<Field>()
        fun field(key: String, label: String, def: String, numeric: Boolean = false) { f += Field(key, label, def, numeric) }
        fun text(x: Float, y: Float, w: Float, h: Float, s: String, pt: Float, bold: Boolean = false, align: Align = Align.LEFT,
                 rot: Float = 0f, inv: Boolean = false) { e += Element.Text(x, y, w, h, s, pt, bold, align, rot, inv) }
        /** Vertical text column occupying the box (x, y, w, h), reading top to bottom. */
        fun vtext(x: Float, y: Float, w: Float, h: Float, s: String, pt: Float, bold: Boolean = false) =
            text(x + w / 2 - h / 2, y + h / 2 - w / 2, h, w, s, pt, bold, rot = 90f)
        fun box(x: Float, y: Float, w: Float, h: Float, line: Float = 0.4f, fill: Boolean = false) { e += Element.Rect(x, y, w, h, line, fill) }
        fun hl(x: Float, y: Float, len: Float, t: Float = 0.4f) { e += Element.Rect(x, y, len, t, fill = true) }
        fun vl(x: Float, y: Float, len: Float, t: Float = 0.4f) { e += Element.Rect(x, y, t, len, fill = true) }
        fun code(x: Float, y: Float, w: Float, h: Float, data: String, type: BarcodeType, txt: Boolean = false, rot: Float = 0f) {
            e += Element.Barcode(x, y, w, h, data, type, txt, rot) }
        /** Barcode filling a tall box (x, y, w, h) with bars running horizontally. */
        fun vcode(x: Float, y: Float, w: Float, h: Float, data: String) =
            code(x + w / 2 - h / 2, y + h / 2 - w / 2, h, w, data, BarcodeType.CODE128, rot = 90f)
        /** Black bar with white-looking caption: drawn as filled box + bold text (thermal friendly header). */
        /** Courier logo from /sdcard/PrintLabels/logos (personal copy); falls back to the name as text. */
        fun logo(x: Float, y: Float, w: Float, h: Float, file: String, name: String) {
            e += Element.Image(x, y, w, h, "file:///sdcard/PrintLabels/logos/$file.png", filter = "THRESHOLD", threshold = 170, fallbackText = name) }
        fun header(x: Float, y: Float, w: Float, h: Float, s: String, pt: Float) { box(x, y, w, h, fill = true); text(x + 1, y + 0.5f, w - 2, h, s, pt, true, Align.CENTER, inv = true) }
        fun build() = LabelTemplate(name, w, h, null, e.map { it.withLocked(true) }, f.toList())
    }
    private fun t(name: String, w: Float = 100f, h: Float = 150f, body: B.() -> Unit) = B(name, w, h).apply(body).build()

    // --- couriers (layouts modelled on real labels; logos are plain text) -----------------------
    /** Routing / sack label reconstructed from a photograph; dimensions and barcode type need verification. */
    val sackRouting = t("Routing sack 100 × 150") {
        field("barcode", "Barcode", "1000023446457299")
        field("bagType", "Тип", "чувал")
        field("service", "Разр. усл./Офис", "ВУ/О*")
        field("description", "Описание", "")
        field("supplier", "Доставчик", "-")
        field("contents", "Срок на съдържанието", "")
        field("from", "От", "-")
        field("to", "До", "-")
        field("rc", "Р.Ц.", "")
        field("branch", "пр.", "1")
        field("office", "Офис", "")
        field("date", "Дата", "--  .--")
        field("courier", "Куриер", "")
        field("tourSmall", "Тур — small number", "2")
        field("tour", "Тур", "41 04")
        field("officeLine", "Офис — bottom line", "828 СОФИЯ – КРУМ ПОПОВ (УЛ.)")

        code(9f, 4f, 82f, 20f, "{{barcode}}", BarcodeType.CODE128, txt = true)
        text(7f, 26f, 39f, 4f, "Тип: {{bagType}}", 8f)
        text(51f, 26f, 43f, 4f, "Разр. усл./Офис: {{service}}", 8f)
        text(7f, 31f, 86f, 4f, "Описание: {{description}}", 8f)
        text(7f, 36f, 86f, 4f, "Доставчик: {{supplier}}", 8f)
        text(7f, 41f, 86f, 4f, "Срок на съдържанието: {{contents}}", 8f)
        text(15f, 48f, 75f, 4f, "от: {{from}}", 8f)
        text(15f, 58f, 75f, 4f, "до: {{to}}", 8f)
        box(3f, 66f, 94f, 78f, 0.25f)
        vl(34f, 66f, 24f, 0.25f); vl(48f, 66f, 24f, 0.25f)
        hl(3f, 90f, 94f, 0.25f); hl(3f, 114f, 94f, 0.25f)
        vl(40f, 90f, 24f, 0.25f)
        text(5f, 67f, 27f, 4f, "Р.Ц.", 8f)
        text(35f, 67f, 12f, 4f, "пр.", 8f)
        text(49f, 67f, 45f, 4f, "офис", 8f)
        text(5f, 72f, 27f, 17f, "{{rc}}", 25f, true, Align.CENTER)
        text(35f, 72f, 12f, 17f, "{{branch}}", 36f, true, Align.CENTER)
        text(49f, 72f, 45f, 17f, "{{office}}", 25f, true, Align.CENTER)
        text(5f, 91f, 32f, 4f, "Дата", 8f)
        text(41f, 91f, 54f, 4f, "Куриер", 8f)
        text(5f, 99f, 32f, 12f, "{{date}}", 18f, true, Align.CENTER)
        text(41f, 98f, 54f, 14f, "{{courier}}", 14f)
        text(5f, 115f, 20f, 4f, "Тур", 8f)
        text(27f, 121f, 12f, 14f, "{{tourSmall}}", 24f, true, Align.CENTER)
        text(39f, 118f, 52f, 18f, "{{tour}}", 38f, true, Align.CENTER)
        text(5f, 137f, 89f, 5f, "офис {{officeLine}}", 8f)
    }

    val speedy = t("Speedy 100 × 150") {
        field("barcode", "Barcode data", "1000613901772961420005062218", true); field("waybill", "Waybill #", "61390177296", true)
        field("date", "Taken on", "21.04.2021"); field("time", "Time", "15:01"); field("due", "Delivery by", "22.04.2021")
        field("service", "Service", "113 - ГРАДСКИ КУРИЕР - 1 ДЕН")
        field("sender", "Sender", "ГРАФТЕК ООД\nИВАН ИВАНОВ\nгр. СОФИЯ ул. ОХРИД No 53")
        field("recipient", "Recipient", "WWW.3LABELS.COM\nWE LOVE LABELS\nДО ПОИСКВАНЕ В Офис 110 - СОФИЯ - ЦАР СИМЕОН")
        field("content", "Content", "ДОКУМЕНТИ"); field("pack", "Packing", "ПЛИК"); field("weight", "Weight kg", "0.25")
        field("ref1", "Ref 1", ""); field("ref2", "Ref 2", "")
        field("rc", "Р.Ц.", "12"); field("pr", "пр.", "1"); field("officeName", "Office name", "БОЖУРИЩЕ"); field("office", "Office #", "142")
        field("zone", "Zone", "22"); field("zoneSub", "Zone sub", "4"); field("tourA", "Tour", "142"); field("tourB", "Tour 2", "50 6")
        code(4f, 2f, 92f, 16f, "{{barcode}}", BarcodeType.CODE128, txt = true)
        box(2f, 22f, 96f, 126f, 0.3f)
        logo(3f, 23f, 24f, 9f, "speedy", "speedy")
        text(28f, 23f, 36f, 3f, "1 от 1 на {{waybill}}", 5.5f); text(28f, 26.5f, 36f, 3f, "Нал. платеж  ---", 5.5f); text(28f, 29.5f, 36f, 3f, "Обяв.ст.  ---", 5.5f)
        box(65f, 22f, 16f, 11f, 0.3f); text(65.5f, 22.5f, 15f, 3f, "взета на", 5f, align = Align.CENTER)
        text(65.5f, 25.5f, 15f, 4f, "{{date}}", 6.5f, true, Align.CENTER); text(65.5f, 29f, 15f, 4f, "{{time}}", 6.5f, true, Align.CENTER)
        box(81f, 22f, 17f, 11f, 0.3f); text(81.5f, 22.5f, 16f, 3f, "доставка до", 5f, align = Align.CENTER)
        text(81.5f, 25.5f, 16f, 4f, "{{due}}", 6.5f, true, Align.CENTER)
        hl(2f, 33f, 96f, 0.3f); vl(75f, 33f, 70f, 0.3f)
        text(3f, 34f, 72f, 5f, "{{service}}", 8.5f, true); text(76f, 34f, 22f, 3f, "№ на опаковка", 5f)
        hl(2f, 39f, 73f, 0.3f); hl(75f, 39f, 23f, 0.3f)
        text(3f, 39.5f, 30f, 3f, "подател", 5.5f); text(55f, 39.5f, 19f, 3f, "!!! GDPR !!!", 5.5f, align = Align.RIGHT)
        text(3f, 42.5f, 72f, 12f, "{{sender}}", 6.5f)
        text(76f, 40f, 22f, 3f, "документи [X]", 5.5f); text(76f, 43.5f, 22f, 4f, "калк. тегло {{weight}} кг", 5.5f)
        hl(2f, 54f, 96f, 0.3f)
        text(3f, 54.5f, 30f, 3f, "получател", 5.5f); text(55f, 54.5f, 19f, 3f, "!!! GDPR !!!", 5.5f, align = Align.RIGHT)
        text(3f, 57.5f, 72f, 18f, "{{recipient}}", 7f, true)
        text(76f, 55f, 22f, 12f, "КУ  [подат.]\nО   [както к.у.]\nОС", 5f)
        text(76f, 68f, 22f, 14f, "заявка за обр.\nдок. [ ]  р-ка [ ]\nамб. [ ]  пр. [ ]\nп.пр. [ ]", 5f)
        hl(2f, 76f, 73f, 0.3f); text(3f, 76.5f, 25f, 3f, "съдържание:", 5.5f); text(28f, 76.5f, 46f, 3f, "{{content}}", 6f, true, Align.CENTER)
        hl(2f, 80f, 73f, 0.3f); text(3f, 80.5f, 25f, 3f, "вид опаковка:", 5.5f); text(28f, 80.5f, 46f, 3f, "{{pack}}", 6f, true, Align.CENTER)
        hl(2f, 84f, 73f, 0.3f); text(3f, 84.5f, 40f, 3f, "Спиди опаковки:", 5.5f)
        hl(2f, 88f, 96f, 0.3f); text(3f, 88.5f, 40f, 3f, "заб.:", 5.5f); text(76f, 84f, 22f, 4f, "ОПП [ ]  ТПП [ ]", 5f)
        hl(2f, 93f, 96f, 0.3f); text(3f, 93.5f, 45f, 3f, "реф1: {{ref1}}", 5.5f); text(50f, 93.5f, 45f, 3f, "реф2: {{ref2}}", 5.5f)
        hl(2f, 98f, 96f, 0.5f); vl(30f, 98f, 25f, 0.3f); vl(42f, 98f, 25f, 0.3f)
        text(3f, 98.5f, 20f, 4f, "Р.Ц.", 7f, true); text(3f, 101f, 27f, 20f, "{{rc}}", 40f, true, Align.CENTER)
        text(31f, 98.5f, 10f, 4f, "пр.", 7f, true); text(30f, 101f, 12f, 20f, "{{pr}}", 40f, true, Align.CENTER)
        text(43f, 98.5f, 54f, 4f, "офис {{officeName}}", 7f, true); text(43f, 101f, 54f, 20f, "{{office}}", 40f, true, Align.CENTER)
        hl(2f, 123f, 96f, 0.5f); vl(38f, 123f, 20f, 0.3f)
        text(3f, 124f, 26f, 18f, "{{zone}}", 40f, true, Align.CENTER); text(29f, 134f, 9f, 6f, ".{{zoneSub}}", 10f, true)
        text(39f, 124f, 10f, 4f, "тур", 7f, true); text(39f, 133f, 18f, 8f, "{{tourA}}", 12f, true)
        text(55f, 124f, 43f, 18f, "{{tourB}}", 36f, true, Align.CENTER)
        text(3f, 143.5f, 60f, 4f, "ЕКЗЕМПЛЯР НА ПОЛУЧАТЕЛ", 6f, true)
    }

    val econt = t("Econt 100 × 150") {
        field("shipment", "Shipment #", "1050413727796", true)
        field("senderOffice", "Sender office", "(4234) Асеновград"); field("sender", "Sender", "Графтек ООД, We love labels\nАсеновград, тел.0882447006")
        field("recipientOffice", "Recipient office", "(1075) София Опълченска РЦ1200"); field("recipient", "Recipient", "www.3labels.com, We love labels\nСофия, тел.024666759")
        field("info", "Pieces / weight", "брой: 1 , тегло: 1.00, тар. код: 2"); field("descr", "Description", "www.3labels.com"); field("parts", "Parts", "")
        field("total", "Total", "Общо: изплати 0.00лв"); field("services", "Services", "услуги: 0.00лв"); field("cod", "COD", "НП: 0.00лв ()")
        logo(58f, 5f, 38f, 12f, "econt", "ECONT")
        code(4f, 20f, 60f, 16f, "{{shipment}}", BarcodeType.CODE128)
        text(4f, 36.5f, 60f, 4f, "{{shipment}}", 7f, true)
        text(4f, 42f, 40f, 4f, "ПОДАТЕЛ", 7f); hl(4f, 46f, 40f, 0.25f); hl(44f, 43f, 52f, 0.25f)
        text(4f, 47f, 92f, 6f, "{{senderOffice}}", 11f)
        text(4f, 53.5f, 92f, 9f, "{{sender}}", 7.5f)
        text(4f, 63f, 40f, 4f, "ПОЛУЧАТЕЛ", 7f); hl(4f, 67f, 40f, 0.25f); hl(44f, 64f, 52f, 0.25f)
        text(4f, 68f, 72f, 6f, "{{recipientOffice}}", 11f)
        box(80f, 67f, 16f, 10f, 0.25f); text(80f, 67.5f, 16f, 3f, "Офис", 5f, align = Align.CENTER); hl(80f, 72f, 16f, 0.25f)
        text(80f, 72.5f, 16f, 3f, "зона", 5f, align = Align.CENTER)
        text(4f, 75f, 74f, 9f, "{{recipient}}", 7.5f)
        hl(4f, 86f, 92f, 0.25f)
        text(4f, 87f, 92f, 14f, "{{info}}\n{{descr}}\nчасти: {{parts}}", 7.5f)
        text(50f, 104f, 46f, 5f, "{{total}}", 7.5f, align = Align.RIGHT); hl(50f, 108.5f, 46f, 0.25f)
        text(4f, 106f, 40f, 4f, "ПЛАЩАНЕ", 7f); hl(4f, 110f, 40f, 0.25f)
        text(4f, 111f, 40f, 4f, "{{services}}", 7.5f); text(50f, 111f, 46f, 4f, "{{cod}}", 7.5f, align = Align.CENTER)
        text(6f, 138f, 88f, 8f, "Доставка на пратка съгласно общите условия на Еконт Експрес ЕООД\nпубликувани на www.econt.com", 5.5f, align = Align.CENTER)
    }

    val dpd = t("DPD 100 × 150") {
        field("recipient", "Recipient", "ABCD Technology\nProf. Holst\nHigh Tech Campus 1\nHTC 45 - Gebouw 26\n5656AE Eindhoven\nNL - NETHERLANDS")
        field("sender", "Sender", "Sender account 206143\nDPD Nederland B.V.\nD.P.D. Westervelden\nPakket Onderweg 1\nNL - 5688HB Oirschot\n+31612345678")
        field("depotInfo", "Depot", "0522 / DPD (Nederland) B.V.\nWestfields 1410\nNL-5688HA Oirschot")
        field("contact", "Contact", "Anton Philips"); field("info", "Info", ""); field("consignment", "Consignment", "05222835034925")
        field("packages", "Packages", "1 of 1"); field("weight", "Weight", "5 Kg"); field("ref1", "Ref 1", "First Ref"); field("ref2", "Ref 2", "Second Ref")
        field("depot", "Depot #", "0522"); field("parcel", "Parcel # rest", "2835 0349 25X"); field("serviceCode", "Service code", "D")
        field("sort", "Sort code", "NL-DPD-0522"); field("route", "Route", "101-NL-5656AE"); field("tour", "Tour", "134")
        field("stamp", "Stamp line", "12-12-24 10:50-24120202-206143-Shipper 2.3"); field("barcode", "Barcode", "%0056566AE05222835034925101528", true)
        text(15f, 1.5f, 70f, 5f, "Your delivery experts", 9f, align = Align.CENTER); logo(83f, 0.5f, 15f, 6.5f, "dpd", "dpd")
        hl(2f, 7f, 96f, 0.3f)
        text(4f, 9f, 60f, 32f, "{{recipient}}", 9.5f, true)
        vl(64f, 7f, 40f, 0.3f); vl(86f, 7f, 40f, 0.3f)
        vtext(65f, 8f, 21f, 38f, "{{sender}}", 5f); vtext(87f, 8f, 11f, 38f, "{{depotInfo}}", 5f)
        hl(2f, 47f, 96f, 0.3f); vl(50f, 47f, 25f, 0.3f)
        text(4f, 49f, 46f, 4f, "Contact   {{contact}}", 7f, true); text(4f, 55f, 46f, 4f, "Info  {{info}}", 7f)
        text(4f, 61f, 46f, 4f, "Consignment   {{consignment}}", 7f, true)
        text(51f, 48f, 13f, 4f, "Packages", 6.5f, align = Align.CENTER); text(51f, 52f, 13f, 5f, "{{packages}}", 8f, align = Align.CENTER)
        text(51f, 58f, 13f, 4f, "Weight", 6.5f, align = Align.CENTER); text(51f, 62f, 13f, 5f, "{{weight}}", 8f, align = Align.CENTER)
        hl(2f, 66f, 48f, 0.3f)
        code(66f, 49f, 30f, 30f, "{{barcode}}", BarcodeType.QR)
        text(4f, 67f, 46f, 8f, "Ref1: {{ref1}}\nRef2: {{ref2}}", 6f)
        hl(2f, 82f, 96f, 0.6f)
        text(3f, 84f, 80f, 7f, "{{depot}} {{parcel}}", 12f, true); text(86f, 83f, 12f, 6f, "{{serviceCode}}", 11f, align = Align.CENTER)
        text(86f, 89f, 12f, 3f, "Service", 5f, align = Align.CENTER)
        text(4f, 93f, 92f, 11f, "{{sort}}", 22f, align = Align.CENTER)
        text(3f, 104f, 28f, 10f, "{{depot}}", 18f, true); text(30f, 105f, 40f, 4f, "{{route}}", 7f, align = Align.CENTER)
        text(25f, 110f, 50f, 3f, "{{stamp}}", 4.5f, align = Align.CENTER); text(70f, 104f, 26f, 10f, "{{tour}}", 18f, align = Align.RIGHT)
        code(4f, 116f, 92f, 32f, "{{barcode}}", BarcodeType.CODE128, txt = true)
    }

    /** ACS is a landscape label: 150 x 100 mm, rotated automatically when printed on a 100 mm roll. */
    val acs = t("ACS 150 × 100", 150f, 100f) {
        field("awb", "AWB Nr", "2753934282", true); field("origin", "Origin", "ΘΣ"); field("time", "Time", "11:34")
        field("company", "Company line", "PACKETA INTERNATIONAL S.R.O\nΕΔΡΑ 5th km Thessaloniki-Athens Nat. Road  Τ.Κ. 30000\nΑ.Φ.Μ. Z02018799")
        field("sName", "Sender name", "Packeta International - Packeta Sup"); field("sAddr", "Sender address", "5th km Thessaloniki-Athens Nat. R")
        field("sZip", "Sender ZIP", "30000"); field("sCity", "Sender city", "Kalochori"); field("sTel", "Sender tel", "+302111991183")
        field("rName", "Receiver name", "Doe Joe"); field("rCompany", "Receiver company", ""); field("rAddr", "Receiver address", "Οδός Σόλωνος 45")
        field("rZip", "Receiver ZIP", "10672"); field("rCity", "Receiver city", "Αθήνα"); field("rTel", "Receiver mobile", "+300000000000")
        field("cust", "Cust. code", "2ΟΣ304978"); field("debit", "Debit", "ΑΠΟΣΤΟΛΕΑ"); field("date", "Date", "03/06/2026"); field("product", "Product", "ΑΝ")
        field("weight", "Weight", "5.00"); field("pieces", "Pieces", "1"); field("cod", "COD total", "80,00 €"); field("pay", "Payment", "ΜΕΤΡΗΤΑ")
        field("notes", "Notes", "Lorem ipsum dolor sit amet"); field("dest", "Destination", "ΓΙ"); field("destCode", "Destination code", "0102")
        box(1f, 1f, 148f, 98f, 0.3f)
        logo(2f, 2f, 22f, 12f, "acs", "ACS")
        vcode(4f, 18f, 18f, 72f, "{{awb}}")
        vl(25f, 1f, 98f, 0.3f)
        text(26f, 2f, 22f, 3f, "Αρ.Αποστολής/AWB Nr", 4.5f, align = Align.CENTER); text(26f, 5.5f, 22f, 6f, "{{awb}}", 10f, true, Align.CENTER)
        vl(49f, 1f, 13f, 0.3f); text(50f, 2f, 14f, 3f, "Προέλευση/Origin", 4.5f, align = Align.CENTER); text(50f, 6f, 14f, 6f, "{{origin}}", 9f, true, Align.CENTER)
        vl(65f, 1f, 13f, 0.3f); text(66f, 2f, 66f, 11f, "{{company}}", 4.5f, align = Align.CENTER)
        vl(133f, 1f, 13f, 0.3f); text(134f, 2f, 15f, 3f, "Ώρα/Time", 4.5f, align = Align.CENTER); text(134f, 7f, 15f, 4f, "{{time}}", 6f, align = Align.CENTER)
        hl(25f, 14f, 124f, 0.3f); vl(92f, 14f, 76f, 0.3f)
        text(27f, 15f, 64f, 4f, "ΑΠΟΣΤΟΛΕΑΣ / SENDER", 7f, true)
        text(27f, 20f, 64f, 30f, "Όνομα/Name  {{sName}}\nΔιεύθυνση/Address  {{sAddr}}\nΤΚ/ZipCode  {{sZip}}    Πόλη/City  {{sCity}}\nΤηλ./Tel.  {{sTel}}", 5.5f)
        hl(25f, 50f, 67f, 0.3f)
        text(27f, 51f, 64f, 4f, "ΠΑΡΑΛΗΠΤΗΣ / RECEIVER", 7f, true)
        text(27f, 56f, 64f, 32f, "Όνομα/Name  {{rName}}\nΕταιρία/Όροφος  {{rCompany}}\nΔιεύθυνση/Address  {{rAddr}}\nΤΚ/ZipCode  {{rZip}}    Πόλη/City  {{rCity}}\nΚιν./Cell.  {{rTel}}", 6f, true)
        text(94f, 15f, 54f, 30f, "Κωδ.Πελ./Cust. Code  {{cust}}\nΧρέωση/Debit  {{debit}}\nΗμερομ./Date  {{date}}\nΠροϊόν/Products  {{product}}\nΒάρος/Weight  {{weight}}    Τεμ./Pieces  {{pieces}}\nΑντ/ση/C.o.d.  [✓]\nΠοσό/Total  {{cod}}  {{pay}}", 5.5f, true)
        hl(92f, 46f, 57f, 0.3f); text(94f, 47f, 54f, 4f, "ΠΑΡΑΤΗΡΗΣΕΙΣ/NOTES", 6f, true); text(94f, 51f, 54f, 8f, "{{notes}}", 5.5f)
        hl(92f, 60f, 57f, 0.3f); vl(124f, 60f, 30f, 0.3f)
        logo(94f, 62f, 28f, 14f, "acs", "ACS")
        text(94f, 79f, 28f, 8f, "www.acscourier.net", 5.5f, align = Align.CENTER)
        text(125f, 61f, 24f, 8f, "Προορισμός\nDestination", 6f, true, Align.CENTER)
        text(125f, 69f, 24f, 13f, "{{dest}}", 28f, true, Align.CENTER); text(125f, 82f, 24f, 7f, "{{destCode}}", 12f, align = Align.CENTER)
        hl(25f, 90f, 124f, 0.3f)
        text(26f, 91f, 122f, 8f, "ACS A.E.E. - Έδρα Πέτρου Ράλλη 36-38 Τ.Κ. 12241 Αιγάλεω Αττικής\nΟι γενικοί όροι μεταφοράς ισχύουν σύμφωνα με τους όρους της ACS", 4.5f, align = Align.CENTER)
    }

    val novaPost = t("Nova Post 100 × 150") {
        field("company", "Company", "NOVA POST Poland Sp. Z o. o.\nnovapost.com\n+48573504069\nsupport@novapost.pl")
        field("barcode", "Barcode", "SHPL5186035065", true); field("country", "Country", "PL")
        field("numA", "Number", "SH PL  518603"); field("numB", "Number end", "5065")
        field("city", "City", "WARSZAWA"); field("parcels", "Parcels", "4")
        field("sender", "Sender", "Ts Tetiana\n+48 000 000 000\nWarszawa, oddział 03/5"); field("recipient", "Recipient", "Djkk Olga\n+48 000 000 000\nWarszawa, oddział 01/4")
        field("desc", "Description", "book"); field("value", "Declared value", "4 PLN"); field("order", "Customer order", "")
        field("date", "Accepted", "2024-05-24 13:50:10"); field("main", "Main number", "SH PL 518603 5065")
        field("kg", "Weight", "2 kg"); field("vol", "Volume weight", "1.75 kg\n(vol.)"); field("size", "Size", "S"); field("n", "Piece", "1"); field("of", "Of", "1")
        box(1f, 1f, 98f, 128f, 0.4f)
        logo(3f, 3f, 42f, 17f, "novapost", "NOVA POST")
        text(50f, 3f, 47f, 16f, "{{company}}", 6f, true, Align.RIGHT)
        code(4f, 21f, 76f, 18f, "{{barcode}}", BarcodeType.CODE128)
        box(82f, 25f, 16f, 14f, fill = true); text(82f, 27f, 16f, 10f, "{{country}}", 18f, true, Align.CENTER, inv = true)
        text(4f, 40f, 62f, 10f, "{{numA}}", 19f); text(66f, 40f, 30f, 10f, "{{numB}}", 19f, true, Align.RIGHT)
        box(1f, 52f, 70f, 14f, fill = true); text(1f, 55f, 70f, 10f, "{{city}}", 16f, true, Align.CENTER, inv = true)
        box(71f, 52f, 28f, 6f, fill = true); text(71f, 52.5f, 28f, 5f, "▣", 10f, true, Align.CENTER, inv = true)
        text(71f, 58.5f, 28f, 7f, "{{parcels}}", 14f, true, Align.CENTER)
        box(1f, 66f, 98f, 6f, fill = true); vl(50f, 66f, 36f, 0.4f)
        text(2f, 66.5f, 47f, 5f, "Nadawca:", 10f, inv = true); text(52f, 66.5f, 47f, 5f, "Odbiorca:", 10f, inv = true)
        text(2f, 73f, 47f, 28f, "{{sender}}", 9f); text(52f, 73f, 46f, 28f, "{{recipient}}", 9f)
        hl(1f, 102f, 98f, 0.4f); vl(66f, 102f, 27f, 0.4f); vl(80f, 102f, 27f, 0.4f)
        text(2f, 103f, 64f, 24f, "Opis: {{desc}}\nZadeklarowana wartość: {{value}}\nZamówienie klienta: {{order}}\nData przyjęcia: {{date}}\nGłówny numer: {{main}}", 6f, true)
        text(66f, 103f, 14f, 5f, "{{kg}}", 7f, true, Align.CENTER); hl(66f, 109f, 14f, 0.3f)
        text(66f, 110f, 14f, 9f, "{{vol}}", 6f, true, Align.CENTER); hl(66f, 120f, 14f, 0.3f)
        text(66f, 121f, 14f, 7f, "{{size}}", 10f, true, Align.CENTER)
        text(80f, 104f, 19f, 9f, "{{n}}", 18f, true, Align.CENTER); hl(84f, 115f, 11f, 0.5f); text(80f, 117f, 19f, 9f, "{{of}}", 18f, true, Align.CENTER)
    }

    // --- planners, A4 -----------------------------------------------------------------------
    val todoA4 = t("To-do list A4", 210f, 297f) {
        field("title", "Title", "To do"); field("date", "Date", "")
        text(15f, 12f, 120f, 12f, "{{title}}", 24f, true); text(140f, 16f, 55f, 8f, "{{date}}", 12f, align = Align.RIGHT)
        hl(15f, 26f, 180f, 0.6f)
        for (col in 0..1) for (r in 0 until 24) {
            val x = 15f + col * 92f; val y = 34f + r * 10.5f
            box(x, y, 5f, 5f, 0.35f); hl(x + 8f, y + 5f, 80f, 0.2f)
        }
    }
    val linedA4 = t("Lined paper A4", 210f, 297f) {
        field("title", "Title", "")
        text(15f, 10f, 180f, 10f, "{{title}}", 16f, true)
        vl(30f, 20f, 267f, 0.3f)
        var y = 28f; while (y < 285f) { hl(15f, y, 180f, 0.2f); y += 8f }
    }
    val gridA4 = t("Grid paper A4 (5 mm)", 210f, 297f) {
        var x = 15f; while (x <= 195.01f) { vl(x, 15f, 270f, if (((x - 15f) / 5f).toInt() % 5 == 0) 0.3f else 0.12f); x += 5f }
        var y = 15f; while (y <= 285.01f) { hl(15f, y, 180f, if (((y - 15f) / 5f).toInt() % 5 == 0) 0.3f else 0.12f); y += 5f }
    }
    val weekPlanA4 = t("Week plan A4", 210f, 297f) {
        field("week", "Week", "Week")
        text(15f, 10f, 180f, 12f, "{{week}}", 22f, true)
        val days = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday", "Notes")
        days.forEachIndexed { i, d ->
            val x = 15f + (i % 2) * 92f; val y = 28f + (i / 2) * 65f
            box(x, y, 88f, 61f, 0.4f); header(x, y, 88f, 7f, d, 10f)
            for (l in 1..6) hl(x + 3f, y + 7f + l * 8f, 82f, 0.15f)
        }
    }

    val returnLabel = t("Return label 100 × 150") {
        field("rma", "Return #", "RMA-2026-0001"); field("customer", "Customer", "Ivan Ivanov\nPlovdiv")
        field("shop", "Return to", "My Shop Ltd. – Returns\nSofia, bul. Vitosha 1"); field("reason", "Reason", "Wrong size")
        box(2f, 2f, 96f, 146f, line = 0.8f)
        header(2f, 2f, 96f, 16f, "RETURN", 26f)
        text(4f, 22f, 40f, 4f, "RETURN TO", 7f, true); text(4f, 26f, 92f, 20f, "{{shop}}", 14f, true)
        hl(2f, 50f, 96f)
        text(4f, 52f, 40f, 4f, "FROM", 7f, true); text(4f, 56f, 92f, 14f, "{{customer}}", 10f)
        hl(2f, 72f, 96f)
        code(6f, 75f, 88f, 30f, "{{rma}}", BarcodeType.CODE128, txt = true)
        text(4f, 110f, 92f, 6f, "Reason: {{reason}}", 10f)
        code(37f, 118f, 26f, 26f, "{{rma}}", BarcodeType.QR)
    }

    val fragile = t("Fragile / handling 100 × 150") {
        field("note", "Note", "HANDLE WITH CARE")
        box(2f, 2f, 96f, 146f, line = 1.2f)
        header(2f, 2f, 96f, 26f, "FRAGILE", 44f)
        // simple glass symbol made of boxes
        box(38f, 38f, 24f, 22f, line = 1.2f); vl(49.4f, 60f, 18f, 1.2f); hl(40f, 78f, 20f, 1.2f)
        text(4f, 86f, 92f, 12f, "{{note}}", 18f, true, Align.CENTER)
        text(4f, 104f, 92f, 10f, "▲ THIS SIDE UP ▲", 18f, true, Align.CENTER)
        text(4f, 120f, 92f, 10f, "Do not drop · Keep dry", 13f, align = Align.CENTER)
    }

    val address100x50 = t("Address label 100 × 50", 100f, 50f) {
        field("name", "Name", "Ivan Ivanov"); field("address", "Address", "ul. Glavna 5\n4000 Plovdiv\nBulgaria")
        text(5f, 4f, 90f, 9f, "{{name}}", 16f, true); text(5f, 15f, 90f, 30f, "{{address}}", 12f)
    }

    val price50x30 = t("Price tag 50 × 30", 50f, 30f) {
        field("product", "Product", "Coffee 250 g"); field("price", "Price", "9.99"); field("ean", "EAN-13", "3800123456787", true)
        text(2f, 1.5f, 46f, 5f, "{{product}}", 8f, true)
        text(2f, 6.5f, 46f, 9f, "{{price}} €", 18f, true, Align.RIGHT)
        code(2f, 16f, 46f, 13f, "{{ean}}", BarcodeType.EAN13, txt = true)
    }

    val asset60x40 = t("Inventory / asset 60 × 40", 60f, 40f) {
        field("asset", "Asset ID", "INV-000123"); field("owner", "Owner", "IT dept."); field("desc", "Description", "Laptop")
        box(1f, 1f, 58f, 38f, 0.3f)
        code(3f, 4f, 22f, 22f, "{{asset}}", BarcodeType.DATA_MATRIX)
        text(27f, 4f, 31f, 8f, "{{asset}}", 10f, true); text(27f, 13f, 31f, 6f, "{{desc}}", 8f)
        text(27f, 20f, 31f, 6f, "{{owner}}", 8f)
        code(3f, 28f, 54f, 9f, "{{asset}}", BarcodeType.CODE128)
    }

    val wifi50x50 = t("QR / Aztec square 50 × 50", 50f, 50f) {
        field("data", "QR data", "https://example.org"); field("caption", "Caption", "Scan me")
        code(7f, 3f, 36f, 36f, "{{data}}", BarcodeType.QR)
        text(2f, 41f, 46f, 7f, "{{caption}}", 10f, true, Align.CENTER)
    }

    val shelf70x30 = t("Shelf / bin 70 × 30", 70f, 30f) {
        field("bin", "Bin", "A-01-03"); field("sku", "SKU", "SKU-55821")
        text(2f, 2f, 40f, 14f, "{{bin}}", 24f, true)
        text(2f, 18f, 40f, 8f, "{{sku}}", 10f)
        code(44f, 2f, 24f, 24f, "{{bin}}", BarcodeType.AZTEC)
    }
}
