package `in`.shvms.trackme.ui.history

internal data class JoinLabels(
    val join: String,
    val undo: String,
    val gap: String,
    val credit: String,
    val imported: String,
    val changed: String,
)

internal fun joinLabels(language: String): JoinLabels = when (language) {
    "de" -> JoinLabels("Verbinden", "Verbindung lösen", "Pause", "%s zählen zum Fortschritt · Importe ausgeschlossen", "Importe zählen nicht zum Fortschritt", "Auswahl erneut prüfen")
    "es" -> JoinLabels("Unir", "Deshacer unión", "Pausa", "%s para el progreso · sin tramos importados", "Las importaciones no cuentan para el progreso", "Revisa la selección")
    "fr" -> JoinLabels("Réunir", "Annuler la fusion", "Pause", "%s pour la progression · hors imports", "Les imports ne comptent pas pour la progression", "Vérifiez la sélection")
    "hi" -> JoinLabels("जोड़ें", "अलग करें", "विराम", "प्रगति में %s शामिल · आयातित हिस्से बाहर", "आयातित यात्राएँ प्रगति में शामिल नहीं हैं", "चयन फिर जाँचें")
    "ja" -> JoinLabels("結合", "結合を解除", "休憩", "進捗に %s を加算（インポート分を除く）", "インポート分は進捗の対象外です", "選択を確認してください")
    "zh" -> JoinLabels("合并", "撤销合并", "暂停", "%s 计入进度 · 不含导入路段", "导入的行程不计入进度", "请检查所选行程")
    else -> JoinLabels("Join rides", "Undo join", "Pause", "Counts %s toward progress · imported legs excluded", "Imported rides don’t count toward progress", "Check the selected rides again")
}
