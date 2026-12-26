package org.oricoprint.model

/** Handling stickers and fun labels copied to /sdcard/PrintLabels. All 100 x 150 mm, no fields needed. */
object SharedLabels {
    private fun label(name: String, body: MutableList<Element>.() -> Unit) =
        LabelTemplate(name = name, pageWidthMm = 100f, pageHeightMm = 150f, elements = mutableListOf<Element>().apply(body).map { it.withLocked(true) })

    private fun MutableList<Element>.frame(t: Float = 1.2f) = add(Element.Rect(3f, 3f, 94f, 144f, t))
    private fun MutableList<Element>.banner(y: Float, h: Float, s: String, pt: Float) {
        add(Element.Rect(3f, y, 94f, h, fill = true))
        add(Element.Text(3f, y + 1f, 94f, h, s, pt, true, Align.CENTER))
    }
    private fun MutableList<Element>.text(y: Float, h: Float, s: String, pt: Float, bold: Boolean = true) =
        add(Element.Text(5f, y, 90f, h, s, pt, bold, Align.CENTER))

    /** Wine-glass symbol from boxes (thermal friendly, no font needed). */
    private fun MutableList<Element>.glass(cx: Float, y: Float) {
        add(Element.Rect(cx - 13f, y, 26f, 24f, 1.6f))
        add(Element.Rect(cx - 0.9f, y + 24f, 1.8f, 18f, fill = true))
        add(Element.Rect(cx - 11f, y + 42f, 22f, 1.8f, fill = true))
    }

    /** Up arrow built from rotated boxes and a shaft. */
    private fun MutableList<Element>.arrowUp(cx: Float, y: Float, len: Float = 40f) {
        add(Element.Rect(cx - 2.5f, y + 8f, 5f, len - 8f, fill = true))
        add(Element.Rect(cx - 11f, y + 6f, 16f, 5f, fill = true, rotation = -45f))
        add(Element.Rect(cx - 5f, y + 6f, 16f, 5f, fill = true, rotation = 45f))
    }

    /** Editable equivalent of the calibration wizard's 100 × 150 mm check frame. */
    val calibrationCheck = label("Calibration check frame 100 × 150") {
        add(Element.Rect(0.25f, 0.25f, 99.5f, 149.5f, strokeMm = 0.5f))
        add(Element.Rect(3f, 3f, 94f, 144f, strokeMm = 0.5f))
        for (x in 10..90 step 10) {
            if (x in 20..80) {
                add(Element.Rect(x.toFloat(), 0f, 0.13f, 70f, fill = true))
                add(Element.Rect(x.toFloat(), 79f, 0.13f, 71f, fill = true))
            } else add(Element.Rect(x.toFloat(), 0f, 0.13f, 150f, fill = true))
        }
        for (y in 10..140 step 10) add(Element.Rect(0f, y.toFloat(), 100f, 0.13f, fill = true))
        add(Element.Text(2f, 70f, 96f, 9f, "100 mm · outer frame on the edge", 11f, bold = true, align = Align.CENTER))
    }

    val fragile = label("Fragile") {
        frame(); banner(3f, 26f, "FRAGILE", 44f); glass(50f, 40f)
        text(92f, 14f, "HANDLE WITH CARE", 20f); text(110f, 10f, "Do not drop · Do not throw", 12f, false)
    }
    val chuplivo = label("Чупливо") {
        frame(); banner(3f, 26f, "ЧУПЛИВО", 42f); glass(50f, 40f)
        text(92f, 14f, "ВНИМАТЕЛНО!", 22f); text(110f, 10f, "Да не се хвърля · Да не се обръща", 11f, false)
    }
    val fragileBg = label("Fragile Чупливо") {
        frame(); banner(3f, 22f, "FRAGILE", 36f); banner(26f, 22f, "ЧУПЛИВО", 34f); glass(50f, 56f)
        text(106f, 12f, "Handle with care · Внимателно", 12f)
    }
    val sideUp = label("This side up") {
        frame(); banner(3f, 22f, "THIS SIDE UP", 30f)
        arrowUp(30f, 38f, 60f); arrowUp(70f, 38f, 60f)
        text(104f, 12f, "Keep upright", 20f); text(120f, 10f, "Do not turn over", 13f, false)
    }
    val sideUpBg = label("Тази страна нагоре") {
        frame(); banner(3f, 22f, "ГОРЕ ↑", 34f)
        arrowUp(30f, 38f, 60f); arrowUp(70f, 38f, 60f)
        text(104f, 12f, "Тази страна нагоре", 18f); text(120f, 10f, "Да не се обръща", 13f, false)
    }
    val keepDry = label("Keep dry") {
        frame(); banner(3f, 22f, "KEEP DRY", 36f)
        add(Element.Rect(26f, 40f, 48f, 4f, fill = true)); add(Element.Rect(48f, 44f, 4f, 30f, fill = true))   // umbrella
        add(Element.Rect(30f, 32f, 40f, 10f, 1.4f))
        text(90f, 14f, "Пази от влага", 20f)
    }

    // --- memes (text-only, original jokes; no third-party images) ---------------------------
    /** Picture memes on public-domain paintings (Wikimedia Commons, see assets/memes/CREDITS.txt). */
    private fun meme(name: String, top: String, img: String, bottom: String, small: String = "") = label(name) {
        frame(0.6f)
        text(6f, 22f, top, 20f)
        add(Element.Image(8f, 29f, 84f, 86f, "asset:///memes/$img.jpg"))
        text(117f, 22f, bottom, 15f)
        if (small.isNotEmpty()) text(140f, 6f, small, 8f, false)
    }
    val memes = listOf(
        meme("Meme - delivered", "WHEN TRACKING SAYS\n\"DELIVERED\"", "scream", "...and the parcel\nis not here"),
        meme("Meme - доставена", "КОГАТО ПИШЕ\n\"ДОСТАВЕНА\"", "scream", "...а пратката\nя няма"),
        meme("Meme - polite smile", "ME, SMILING POLITELY", "mona", "while the courier\nthrows my parcel"),
        meme("Meme - shipping conditions", "SHIPPING CONDITIONS", "wave", "Keep dry.\nGood luck.", "Fragile · Чупливо"),
        meme("Meme - waiting for courier", "WAITING FOR\nMY COURIER", "wanderer", "Day 14.\nStill hopeful."),
        meme("Meme - this side up", "THIS SIDE UP", "gothic", "Inspected and\napproved. Barely."),
        meme("Meme - order history", "ME LOOKING AT\nMY ORDER HISTORY", "pearl", "...we need to talk"),
        meme("Meme - home office", "MY HOME OFFICE", "diogenes", "Deliver to the\nbarrel, please"),
        meme("Meme - tracked all week", "ME AFTER TRACKING\nTHIS PARCEL ALL WEEK", "vangogh", "Please handle\nwith care"),
    )

    val all: List<LabelTemplate> = listOf(fragile, chuplivo, fragileBg, sideUp, sideUpBg, keepDry) + memes
}
