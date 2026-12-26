package app.dnsleaf

data class Palette(
    val title: String, val theme: Int, val dark: Boolean,
    val paper: Int, val card: Int, val ink: Int, val muted: Int,
    val accent: Int, val tint: Int, val hero: Int, val heading: Int,
    val onAccent: Int, val alert: Int, val onAlert: Int,
    val activeCard: Int, val activeButton: Int
)

val palettes = listOf(
    Palette("鲸蓝", R.style.Ocean, false,
        0xffEFF7FA.toInt(), 0xffFFFFFF.toInt(), 0xff0A3451.toInt(), 0xff476578.toInt(), 0xff0868A2.toInt(), 0xffD9F2FB.toInt(),
        0xffD4F4F6.toInt(), 0xff083865.toInt(), 0xffFFFFFF.toInt(), 0xffB34435.toInt(), 0xffFFEEE9.toInt(),
        0xffBAF3FA.toInt(), 0xff0079BE.toInt()),
    Palette("雾白靛蓝", R.style.Leaf0, false,
        0xffF3F5FB.toInt(), 0xffFFFFFF.toInt(), 0xff182341.toInt(), 0xff596584.toInt(), 0xff4359D2.toInt(), 0xffE9EDFF.toInt(),
        0xffFFFFFF.toInt(), 0xff182341.toInt(), 0xffFFFFFF.toInt(), 0xffC3493D.toInt(), 0xffFFEFEA.toInt(),
        0xffDFE7FF.toInt(), 0xff4659F7.toInt()),
    Palette("深海冰蓝", R.style.Leaf1, true,
        0xff0D1421.toInt(), 0xff172234.toInt(), 0xffEBF2FF.toInt(), 0xffA2B2C9.toInt(), 0xff8CCBFF.toInt(), 0xff213F5E.toInt(),
        0xff192C44.toInt(), 0xffEBF2FF.toInt(), 0xff10243D.toInt(), 0xffFFA695.toInt(), 0xff452E34.toInt(),
        0xff204366.toInt(), 0xff96E6FF.toInt()),
    Palette("岩灰黑白", R.style.Leaf2, false,
        0xffF1F1F0.toInt(), 0xffFFFFFF.toInt(), 0xff202122.toInt(), 0xff616365.toInt(), 0xff222426.toInt(), 0xffE6E7E9.toInt(),
        0xffFFFFFF.toInt(), 0xff202122.toInt(), 0xffFFFFFF.toInt(), 0xffA44A32.toInt(), 0xffFAEDE6.toInt(),
        0xffE8EBF0.toInt(), 0xff404B59.toInt()),
    Palette("暖杏陶橙", R.style.Leaf3, false,
        0xffF8F3ED.toInt(), 0xffFFFDF9.toInt(), 0xff422D26.toInt(), 0xff796457.toInt(), 0xffAD4925.toInt(), 0xffFAE5D7.toInt(),
        0xffFFEBDE.toInt(), 0xff472F23.toInt(), 0xffFFFFFF.toInt(), 0xffA93432.toInt(), 0xffFFE6DF.toInt(),
        0xffFFE0C3.toInt(), 0xffC3440E.toInt()),
    Palette("暮紫薰衣草", R.style.Leaf4, false,
        0xffF6F4FC.toInt(), 0xffFFFFFF.toInt(), 0xff302644.toInt(), 0xff686080.toInt(), 0xff7653B6.toInt(), 0xffEFE7FF.toInt(),
        0xffEDE6FA.toInt(), 0xff302644.toInt(), 0xffFFFFFF.toInt(), 0xffC03F60.toInt(), 0xffFFE9EF.toInt(),
        0xffE7DBFF.toInt(), 0xff8041D4.toInt()),
    Palette("墨夜琥珀", R.style.Leaf5, true,
        0xff151515.toInt(), 0xff242424.toInt(), 0xffF6F3EC.toInt(), 0xffB6B1A8.toInt(), 0xffF3C362.toInt(), 0xff423621.toInt(),
        0xff282622.toInt(), 0xffF9F4E9.toInt(), 0xff2D220E.toInt(), 0xffF79C88.toInt(), 0xff462D2B.toInt(),
        0xff473523.toInt(), 0xffFFDA75.toInt()),
)
