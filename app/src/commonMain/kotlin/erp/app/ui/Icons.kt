package erp.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import erp.core.budget.BillType
import erp.core.budget.GoalCategory
import erp.core.budget.SpendCategory
import erp.core.budget.SubscriptionCategory

/**
 * Uygulamaya özel çizilmiş çizgi simgeler (24×24 ızgara, yuvarlak uçlu 1,8 kalınlık).
 * Dışarıdan simge paketi kullanılmaz; renk, kullanıldığı yerde tint ile verilir.
 */
object Ico {
    private fun icon(name: String, vararg paths: String, filled: Set<Int> = emptySet()): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            paths.forEachIndexed { i, p ->
                if (i in filled) addPath(addPathNodes(p), fill = SolidColor(Color.Black))
                else addPath(
                    addPathNodes(p), stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
                    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    // Gezinme
    val Overview = icon("overview", "M4 15a8 8 0 0 1 16 0", "M12 15l3.5-4.5", "M3 19.5h18", "M12 15m-1 0a1 1 0 1 0 2 0a1 1 0 1 0-2 0")
    val Transactions = icon("transactions", "M8 19.5V4.5", "M4.5 8L8 4.5 11.5 8", "M16 4.5v15", "M12.5 16l3.5 3.5 3.5-3.5")
    val Percent = icon("percent", "M18.5 5.5l-13 13", "M5 7.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0", "M14 16.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0")
    val Layers = icon("layers", "M12 3.5l8.5 4.5-8.5 4.5-8.5-4.5z", "M3.5 12.2l8.5 4.5 8.5-4.5", "M3.5 16.4l8.5 4.5 8.5-4.5")
    val Briefcase = icon("briefcase", "M4 8h16v11.5H4z", "M9 8V6a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2", "M4 13h16", "M11 13v2h2v-2")
    val Repeat = icon("repeat", "M17 3l3.5 3.5L17 10", "M3.5 11V9.5a3 3 0 0 1 3-3h14", "M7 21l-3.5-3.5L7 14", "M20.5 13v1.5a3 3 0 0 1-3 3h-14")
    val Receipt = icon("receipt", "M6 3h12v18l-2.5-1.6L13 21l-2.5-1.6L8 21l-2-1.4z", "M9 8h6", "M9 11.5h6", "M9 15h3.5")

    // Eylemler
    val Plus = icon("plus", "M12 5v14", "M5 12h14")
    val Upload = icon("upload", "M12 15.5V4", "M7.5 8.5L12 4l4.5 4.5", "M4.5 15v3.5a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2V15")
    val Copy = icon("copy", "M8.5 8.5a1 1 0 0 1 1-1h9a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1h-9a1 1 0 0 1-1-1z", "M15.5 7.5V5.5a1 1 0 0 0-1-1h-9a1 1 0 0 0-1 1v10a1 1 0 0 0 1 1h3")
    val Edit = icon("edit", "M4.5 19.5h4l10-10-4-4-10 10z", "M13 7l4 4")
    val Check = icon("check", "M5 12.5l4.5 4.5L19 7.5")
    /** Kapalı zarf: okunmamış bildirim. */
    val Mail = icon("mail", "M3.5 7a1.5 1.5 0 0 1 1.5-1.5h14A1.5 1.5 0 0 1 20.5 7v10a1.5 1.5 0 0 1-1.5 1.5H5A1.5 1.5 0 0 1 3.5 17z", "M4 7l8 6 8-6")
    /** Açık zarf: okunmuş bildirim. */
    val MailOpen = icon("mail-open", "M3.5 10v8a1.5 1.5 0 0 0 1.5 1.5h14a1.5 1.5 0 0 0 1.5-1.5v-8L12 4z", "M3.5 10l8.5 6 8.5-6")
    val Close = icon("close", "M6.5 6.5l11 11", "M17.5 6.5l-11 11")
    val Trash = icon("trash", "M4.5 7h15", "M9.5 7V4.5h5V7", "M6.5 7l1 13h9l1-13", "M10.5 11v5", "M13.5 11v5")
    val Pause = icon("pause", "M9 5.5v13", "M15 5.5v13")
    val Play = icon("play", "M7.5 5v14l11-7z")
    val Next = icon("next", "M4.5 12h14", "M13 6.5l5.5 5.5-5.5 5.5")
    val CopyNext = icon("copy-next", "M4.5 6.5a1 1 0 0 1 1-1h13a1 1 0 0 1 1 1v12.5a1 1 0 0 1-1 1h-13a1 1 0 0 1-1-1z", "M4.5 10h15", "M8.5 3.5v4", "M15.5 3.5v4", "M10 15h5", "M13 13l2 2-2 2")
    val Search = icon("search", "M10.5 17.5a7 7 0 1 0 0-14a7 7 0 0 0 0 14z", "M15.6 15.6l4.4 4.4")
    val Exchange = icon("exchange", "M4.5 8h14", "M14.5 4l4 4-4 4", "M19.5 16h-14", "M9.5 12l-4 4 4 4")
    val Person = icon("person", "M12 11.5a4 4 0 1 0 0-8a4 4 0 0 0 0 8z", "M4.5 20.5a7.5 7.5 0 0 1 15 0")
    val People = icon("people", "M9 11a3.5 3.5 0 1 0 0-7a3.5 3.5 0 0 0 0 7z", "M2.5 20a6.5 6.5 0 0 1 13 0", "M15.5 4.3a3.5 3.5 0 0 1 0 6.4", "M18 13.6a6.5 6.5 0 0 1 3.5 6.4")
    val Sparkle = icon("sparkle", "M11 3.5l1.8 5.2 5.2 1.8-5.2 1.8L11 17.5l-1.8-5.2L4 10.5l5.2-1.8z", "M18.5 15l.8 2.2 2.2.8-2.2.8-.8 2.2-.8-2.2-2.2-.8 2.2-.8z")
    val Calendar = icon("calendar", "M4 6.5a1.5 1.5 0 0 1 1.5-1.5h13A1.5 1.5 0 0 1 20 6.5V19a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 19z", "M4 10h16", "M8 3v4", "M16 3v4")
    val Target = icon("target", "M12 20.5a8.5 8.5 0 1 0 0-17a8.5 8.5 0 0 0 0 17z", "M12 16a4 4 0 1 0 0-8a4 4 0 0 0 0 8z", "M12 12l7-7", "M16 5h3v3")
    val Scissors = icon("scissors", "M6.5 9a2.5 2.5 0 1 0 0-5a2.5 2.5 0 0 0 0 5z", "M6.5 20a2.5 2.5 0 1 0 0-5a2.5 2.5 0 0 0 0 5z", "M8.5 7.5L20 17", "M8.5 16.5L20 7")
    val Sofa = icon("sofa", "M5 11V8.5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2V11", "M3.5 11.5a1.5 1.5 0 0 1 3 0V14h11v-2.5a1.5 1.5 0 0 1 3 0v6h-17z", "M5.5 17.5v2", "M18.5 17.5v2")
    val Laptop = icon("laptop", "M5 6.5a1 1 0 0 1 1-1h12a1 1 0 0 1 1 1V15H5z", "M3 18h18l-1 1.5H4z")
    val Car = icon("car", "M4 16.5v-4l2-5h12l2 5v4z", "M4 12.5h16", "M7 16.5v2", "M17 16.5v2", "M7.5 14.5h.01", "M16.5 14.5h.01")
    val Gift = icon("gift", "M4 10h16v3H4z", "M5.5 13v7h13v-7", "M12 10v10", "M12 10C10.5 6 6.5 6 7.5 8.5c.5 1 2.5 1.5 4.5 1.5z", "M12 10c1.5-4 5.5-4 4.5-1.5c-.5 1-2.5 1.5-4.5 1.5z")
    val Card = icon("card", "M3 7a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z", "M3 10h18", "M7 15h3.5")
    val Command = icon("command", "M9 9h6v6H9z", "M9 9V6.5A2.5 2.5 0 1 0 6.5 9H9", "M15 9V6.5A2.5 2.5 0 1 1 17.5 9H15", "M9 15v2.5A2.5 2.5 0 1 1 6.5 15H9", "M15 15v2.5a2.5 2.5 0 1 0 2.5-2.5H15")
    val Moon = icon("moon", "M19.5 14.5A8 8 0 1 1 9.5 4.5a6.5 6.5 0 0 0 10 10z")
    val Sun = icon("sun", "M12 16a4 4 0 1 0 0-8a4 4 0 0 0 0 8z", "M12 2.5v2", "M12 19.5v2", "M2.5 12h2", "M19.5 12h2", "M5.3 5.3l1.4 1.4", "M17.3 17.3l1.4 1.4", "M5.3 18.7l1.4-1.4", "M17.3 6.7l1.4-1.4")
    val Eye = icon("eye", "M2.5 12s3.5-6.5 9.5-6.5S21.5 12 21.5 12s-3.5 6.5-9.5 6.5S2.5 12 2.5 12z", "M12 14.8a2.8 2.8 0 1 0 0-5.6a2.8 2.8 0 0 0 0 5.6z")
    val EyeOff = icon("eye-off", "M4 4l16 16", "M10 5.7A9.6 9.6 0 0 1 12 5.5c6 0 9.5 6.5 9.5 6.5a16 16 0 0 1-2.6 3.4", "M6.3 7.4C3.9 9.1 2.5 12 2.5 12S6 18.5 12 18.5c1.7 0 3.2-.5 4.4-1.2", "M10 10a2.8 2.8 0 0 0 4 4")
    val Alert = icon("alert", "M12 4l9 15.5H3z", "M12 10v4", "M12 17h.01")
    val Clock = icon("clock", "M12 21a9 9 0 1 0 0-18a9 9 0 0 0 0 18z", "M12 7.5V12l3 2")
    val ArrowDown = icon("arrow-down", "M12 4.5v15", "M6.5 14l5.5 5.5 5.5-5.5")
    val ArrowUp = icon("arrow-up", "M12 19.5v-15", "M6.5 10L12 4.5l5.5 5.5")
    val Wallet = icon("wallet", "M4 7.5a2 2 0 0 1 2-2h11.5v3", "M4 7.5v10.5a2 2 0 0 0 2 2h14V8.5H6a2 2 0 0 1-2-1", "M16 14.2h.01")
    val Menu = icon("menu", "M4 6.5h16", "M4 12h10", "M4 17.5h16")
    val ChevronLeft = icon("chevron-left", "M15 6l-6 6 6 6")
    val Chevron = icon("chevron", "M9.5 6l6 6-6 6")
    val Undo = icon("undo", "M9 14.5L4.5 10 9 5.5", "M4.5 10h10a5 5 0 0 1 0 10H12")

    // Fatura türleri
    val Bolt = icon("bolt", "M13 2.5L4.5 13.5h6.5l-1 8 8.5-11h-6.5z")
    val Flame = icon("flame", "M12 21.5a6.5 6.5 0 0 0 6.5-6.5c0-3.5-2.5-5.5-3.5-9.5-1.8 1.8-2.8 3.6-2.8 5.4-1-.9-1.8-2-2-3.9-2 2-4.7 5-4.7 8a6.5 6.5 0 0 0 6.5 6.5z")
    val Drop = icon("drop", "M12 3s6 6.4 6 11a6 6 0 0 1-12 0c0-4.6 6-11 6-11z", "M9.5 14.5a2.5 2.5 0 0 0 2.5 2.5")
    val Wifi = icon("wifi", "M2.5 9a14 14 0 0 1 19 0", "M5.8 12.5a9.4 9.4 0 0 1 12.4 0", "M9.1 16a4.6 4.6 0 0 1 5.8 0", "M12 19.5h.01")
    val Phone = icon("phone", "M8 2.5h8a1 1 0 0 1 1 1v17a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1v-17a1 1 0 0 1 1-1z", "M10.8 18.5h2.4")
    val Home = icon("home", "M3.5 11L12 3.5l8.5 7.5", "M5.5 9.5v11h13v-11", "M10 20.5v-5.5h4v5.5")
    val Building = icon("building", "M5 21V4.5a1 1 0 0 1 1-1h12a1 1 0 0 1 1 1V21", "M3 21h18", "M9 7.5h.01", "M15 7.5h.01", "M9 11.5h.01", "M15 11.5h.01", "M10.5 21v-4.5h3V21")
    val Image = icon("image", "M4.5 6.5a2 2 0 0 1 2-2h11a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2h-11a2 2 0 0 1-2-2z", "M4.5 16l4.5-4.5 3.5 3.5 2.5-2.5 4.5 4.5", "M15.5 9a1.5 1.5 0 1 0 0-0.01")
    val Folder = icon("folder", "M3.5 7a1.5 1.5 0 0 1 1.5-1.5h4.2l2 2.3H19a1.5 1.5 0 0 1 1.5 1.5v8.7a1.5 1.5 0 0 1-1.5 1.5H5a1.5 1.5 0 0 1-1.5-1.5z", "M8 13.5h8", "M8 16.5h5")
    val Refresh = icon("refresh", "M19.5 12a7.5 7.5 0 1 1-2.2-5.3", "M19.5 4.5v4h-4")
    val Filter = icon("filter", "M4 5.5h16l-6 7.5v5l-4 1.5V13z")
    val Sort = icon("sort", "M7 4.5v15", "M3.5 16l3.5 3.5 3.5-3.5", "M13 6.5h7.5", "M13 11h5.5", "M13 15.5h3.5")
    val Shield = icon("shield", "M12 3.5l7 2.6v5.4c0 4.4-3 7.8-7 9-4-1.2-7-4.6-7-9V6.1z", "M9 12l2.2 2.2L15.5 10")
    val Lock = icon("lock", "M6 10.5h12v9H6z", "M8.5 10.5V8a3.5 3.5 0 0 1 7 0v2.5", "M12 14.5v2")
    val Chart = icon("chart", "M4 20h16", "M6.5 16.5v-5", "M11 16.5V7", "M15.5 16.5v-7", "M20 16.5v-10")
    val Tag = icon("tag", "M3.5 12.2V4.5a1 1 0 0 1 1-1h7.7l8.3 8.3a1.5 1.5 0 0 1 0 2.1l-6.2 6.2a1.5 1.5 0 0 1-2.1 0z", "M8 8h.01")
    val Note = icon("note", "M5 4.5h14v10l-5 5H5z", "M14 19.5v-5h5", "M8.5 9h7", "M8.5 12.5h4")
    val Settings = icon("settings", "M18.69 9.95 L21.13 10.23 L21.13 13.77 L18.69 14.05 L18.18 15.29 L19.71 17.20 L17.20 19.71 L15.29 18.18 L14.05 18.69 L13.77 21.13 L10.23 21.13 L9.95 18.69 L8.71 18.18 L6.80 19.71 L4.29 17.20 L5.82 15.29 L5.31 14.05 L2.87 13.77 L2.87 10.23 L5.31 9.95 L5.82 8.71 L4.29 6.80 L6.80 4.29 L8.71 5.82 L9.95 5.31 L10.23 2.87 L13.77 2.87 L14.05 5.31 L15.29 5.82 L17.20 4.29 L19.71 6.80 L18.18 8.71Z", "M12 15a3 3 0 1 0 0-6a3 3 0 0 0 0 6z")
    val Globe = icon("globe", "M12 21a9 9 0 1 0 0-18a9 9 0 0 0 0 18z", "M3.5 12h17", "M12 3c2.5 2.6 3.7 5.6 3.7 9s-1.2 6.4-3.7 9", "M12 3c-2.5 2.6-3.7 5.6-3.7 9s1.2 6.4 3.7 9")
    val Info = icon("info", "M12 21a9 9 0 1 0 0-18a9 9 0 0 0 0 18z", "M12 11v5.5", "M12 7.8h.01")
    val Bell = icon("bell", "M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 2H4.5z", "M10 20.5a2 2 0 0 0 4 0")
    val Download = icon("download", "M12 4v11", "M7.5 10.5L12 15l4.5-4.5", "M4.5 19.5h15")
    val Table = icon("table", "M4 5.5h16v13H4z", "M4 10h16", "M4 14.5h16", "M10 5.5v13")
    val Coins = icon("coins", "M9 9.5a5 2.5 0 1 0 10 0a5 2.5 0 1 0-10 0", "M9 9.5v4c0 1.4 2.2 2.5 5 2.5s5-1.1 5-2.5v-4", "M5 13a5 2.5 0 0 0 4 2.4", "M5 13v4c0 1.4 2.2 2.5 5 2.5 1 0 2-.2 2.8-.5", "M5 13c0-1.1 1.3-2 3.3-2.4")
    // Harcama kategorileri
    val Cart = icon("cart", "M3.5 4.5h2.2l2 10.5h10.6l1.9-7.5H7", "M9 19.5h.01", "M17 19.5h.01")
    val Cup = icon("cup", "M5 9h11v5a5 5 0 0 1-5 5h-1a5 5 0 0 1-5-5z", "M16 10.5h1.5a2.5 2.5 0 0 1 0 5H16", "M8.5 3.5v3", "M12 3.5v3")
    val Bus = icon("bus", "M5.5 4.5h13v12h-13z", "M5.5 11h13", "M8 19.5v-3", "M16 19.5v-3", "M8.5 14h.01", "M15.5 14h.01")
    val Fuel = icon("fuel", "M5 20V5.5a1.5 1.5 0 0 1 1.5-1.5h6A1.5 1.5 0 0 1 14 5.5V20", "M3.5 20h12", "M7.5 8h4", "M14 10h2a1.5 1.5 0 0 1 1.5 1.5v4a1.5 1.5 0 0 0 3 0V8l-3-3")
    val Shirt = icon("shirt", "M8.5 4l-5 3 2 4 2-1v10h9V10l2 1 2-4-5-3a3.5 3.5 0 0 1-7 0z")
    val Heart = icon("heart", "M12 20s-7.5-4.6-7.5-10A4.5 4.5 0 0 1 12 7a4.5 4.5 0 0 1 7.5 3c0 5.4-7.5 10-7.5 10z")
    val Cross = icon("cross", "M9.5 4h5v5.5H20v5h-5.5V20h-5v-5.5H4v-5h5.5z")
    val Ticket = icon("ticket", "M4 7.5h16v3a2 2 0 0 0 0 3v3H4v-3a2 2 0 0 0 0-3z", "M14 7.5v9")
    val Plane = icon("plane", "M10.5 13.5L4 11l1.5-1.5 7 1L17 6a1.8 1.8 0 0 1 2.5 2.5L15 13l1 7-1.5 1.5-2.5-6.5-3 3v2.5L7.5 22 6 18l-4-1.5L3.5 15H6z")
    val Book = icon("book", "M5 5.5A1.5 1.5 0 0 1 6.5 4H19v14H6.5A1.5 1.5 0 0 0 5 19.5z", "M5 19.5A1.5 1.5 0 0 0 6.5 21H19", "M9 8h6")
    val Dots = icon("dots", "M6 12h.01", "M12 12h.01", "M18 12h.01")

    // Abonelik kategorileri
    val Film = icon("film", "M3.5 6a1.5 1.5 0 0 1 1.5-1.5h14A1.5 1.5 0 0 1 20.5 6v12a1.5 1.5 0 0 1-1.5 1.5H5A1.5 1.5 0 0 1 3.5 18z", "M10 9.2v5.6l4.8-2.8z")
    val Music = icon("music", "M9 18V5.5l11-2V16", "M6.5 20.5a2.5 2.5 0 1 0 0-5a2.5 2.5 0 0 0 0 5z", "M17.5 18.5a2.5 2.5 0 1 0 0-5a2.5 2.5 0 0 0 0 5z")
    val Chip = icon("chip", "M7 7h10v10H7z", "M10 10h4v4h-4z", "M10 3.5V7", "M14 3.5V7", "M10 17v3.5", "M14 17v3.5", "M3.5 10H7", "M3.5 14H7", "M17 10h3.5", "M17 14h3.5")
    val Cloud = icon("cloud", "M7 18.5a4.5 4.5 0 0 1-.6-9 6 6 0 0 1 11.5 1.5A3.8 3.8 0 0 1 17.5 18.5z")
    val Bag = icon("bag", "M5 8h14l-1 12.5H6z", "M9 10.5V7a3 3 0 0 1 6 0v3.5")
    val Gamepad = icon("gamepad", "M7 8h10a4.5 4.5 0 0 1 4.3 5.8l-1 3.2a2 2 0 0 1-3.4.7L15 15.5H9l-1.9 2.2a2 2 0 0 1-3.4-.7l-1-3.2A4.5 4.5 0 0 1 7 8z", "M8 10.5v3", "M6.5 12h3", "M15.5 11.5h.01", "M17 13h.01")
    val News = icon("news", "M4 5.5h13v13a2 2 0 0 0 2 2H6a2 2 0 0 1-2-2z", "M17 9h3v9.5a2 2 0 0 1-2 2", "M7.5 9h6", "M7.5 12.5h6", "M7.5 16h4")
    val Dumbbell = icon("dumbbell", "M6.5 7v10", "M17.5 7v10", "M4 9.5v5", "M20 9.5v5", "M6.5 12h11")
}

val SubscriptionCategory.icon: ImageVector
    get() = when (this) {
        SubscriptionCategory.VIDEO -> Ico.Film
        SubscriptionCategory.MUSIC -> Ico.Music
        SubscriptionCategory.SOFTWARE -> Ico.Chip
        SubscriptionCategory.CLOUD -> Ico.Cloud
        SubscriptionCategory.SHOPPING -> Ico.Bag
        SubscriptionCategory.GAMING -> Ico.Gamepad
        SubscriptionCategory.NEWS -> Ico.News
        SubscriptionCategory.FITNESS -> Ico.Dumbbell
        SubscriptionCategory.PHONE -> Ico.Phone
        SubscriptionCategory.OTHER -> Ico.Repeat
    }

val SubscriptionCategory.color: Color
    get() = when (this) {
        SubscriptionCategory.VIDEO -> Color(0xFFE5484D)
        SubscriptionCategory.MUSIC -> Color(0xFF12A594)
        SubscriptionCategory.SOFTWARE -> Color(0xFF6E56CF)
        SubscriptionCategory.CLOUD -> Color(0xFF0091FF)
        SubscriptionCategory.SHOPPING -> Color(0xFFF76B15)
        SubscriptionCategory.GAMING -> Color(0xFF3E63DD)
        SubscriptionCategory.NEWS -> Color(0xFF8D8D86)
        SubscriptionCategory.FITNESS -> Color(0xFF30A46C)
        SubscriptionCategory.PHONE -> Color(0xFF00A2C7)
        SubscriptionCategory.OTHER -> Color(0xFF7C66DC)
    }

val BillType.icon: ImageVector
    get() = when (this) {
        BillType.ELECTRICITY -> Ico.Bolt
        BillType.GAS -> Ico.Flame
        BillType.WATER -> Ico.Drop
        BillType.INTERNET -> Ico.Wifi
        BillType.PHONE -> Ico.Phone
        BillType.RENT -> Ico.Home
        BillType.DUES -> Ico.Building
        BillType.OTHER -> Ico.Receipt
    }

val BillType.color: Color
    get() = when (this) {
        BillType.ELECTRICITY -> Color(0xFFF5A623)
        BillType.GAS -> Color(0xFFF76B15)
        BillType.WATER -> Color(0xFF0091FF)
        BillType.INTERNET -> Color(0xFF6E56CF)
        BillType.PHONE -> Color(0xFF00A2C7)
        BillType.RENT -> Color(0xFF30A46C)
        BillType.DUES -> Color(0xFF8D8D86)
        BillType.OTHER -> Color(0xFF7C66DC)
    }

val SpendCategory.icon: ImageVector
    get() = when (this) {
        SpendCategory.MARKET -> Ico.Cart
        SpendCategory.FOOD -> Ico.Cup
        SpendCategory.TRANSPORT -> Ico.Bus
        SpendCategory.FUEL -> Ico.Fuel
        SpendCategory.SHOPPING -> Ico.Bag
        SpendCategory.CLOTHING -> Ico.Shirt
        SpendCategory.HEALTH -> Ico.Cross
        SpendCategory.BILLS -> Ico.Receipt
        SpendCategory.DIGITAL -> Ico.Repeat
        SpendCategory.ENTERTAINMENT -> Ico.Ticket
        SpendCategory.TRAVEL -> Ico.Plane
        SpendCategory.EDUCATION -> Ico.Book
        SpendCategory.HOME -> Ico.Home
        SpendCategory.DONATION -> Ico.Heart
        SpendCategory.FINANCE -> Ico.Percent
        SpendCategory.OTHER -> Ico.Dots
    }

val SpendCategory.color: Color
    get() = when (this) {
        SpendCategory.MARKET -> Color(0xFF30A46C)
        SpendCategory.FOOD -> Color(0xFFF76B15)
        SpendCategory.TRANSPORT -> Color(0xFF0091FF)
        SpendCategory.FUEL -> Color(0xFF8D6E63)
        SpendCategory.SHOPPING -> Color(0xFFD6409F)
        SpendCategory.CLOTHING -> Color(0xFFAB4ABA)
        SpendCategory.HEALTH -> Color(0xFFE5484D)
        SpendCategory.BILLS -> Color(0xFFF5A623)
        SpendCategory.DIGITAL -> Color(0xFF6E56CF)
        SpendCategory.ENTERTAINMENT -> Color(0xFFE93D82)
        SpendCategory.TRAVEL -> Color(0xFF00A2C7)
        SpendCategory.EDUCATION -> Color(0xFF3E63DD)
        SpendCategory.HOME -> Color(0xFF12A594)
        SpendCategory.DONATION -> Color(0xFFFF8A65)
        SpendCategory.FINANCE -> Color(0xFF8D8D86)
        SpendCategory.OTHER -> Color(0xFF7C66DC)
    }

val GoalCategory.icon: ImageVector
    get() = when (this) {
        GoalCategory.FURNITURE -> Ico.Sofa
        GoalCategory.ELECTRONICS -> Ico.Laptop
        GoalCategory.HEALTH -> Ico.Cross
        GoalCategory.VEHICLE -> Ico.Car
        GoalCategory.TRAVEL -> Ico.Plane
        GoalCategory.EDUCATION -> Ico.Book
        GoalCategory.CLOTHING -> Ico.Shirt
        GoalCategory.GIFT -> Ico.Gift
        GoalCategory.OTHER -> Ico.Bag
    }

val GoalCategory.color: Color
    get() = when (this) {
        GoalCategory.FURNITURE -> Color(0xFF12A594)
        GoalCategory.ELECTRONICS -> Color(0xFF3E63DD)
        GoalCategory.HEALTH -> Color(0xFFE5484D)
        GoalCategory.VEHICLE -> Color(0xFF8D6E63)
        GoalCategory.TRAVEL -> Color(0xFF00A2C7)
        GoalCategory.EDUCATION -> Color(0xFF6E56CF)
        GoalCategory.CLOTHING -> Color(0xFFAB4ABA)
        GoalCategory.GIFT -> Color(0xFFE93D82)
        GoalCategory.OTHER -> Color(0xFFF76B15)
    }
