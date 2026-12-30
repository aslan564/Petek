/*
 * Pətək — multi-agent AI test platform. https://github.com/aslan564/Petek
 * Copyright (c) 2026 Kodcraft. Author: Aslan Aslanov.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in
 * compliance with the License. You may obtain a copy of the License at https://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software distributed under the License is
 * distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and limitations under the License.
 */

package az.petek.agent.application.runs

/** Words of sites that code reads to tell what a site answered, beyond the languages under test (en, az, ru). */
internal object SiteWords {
    /** How sites in other languages turn a form down; added to each function's own list. */
    const val OTHER_REFUSALS =
        "eroare|incorect|obligatori|completa[tț]i|introduce[tț]i|nu (coincid|este|exist|poate)|" +
            "zaten (var|mevcut|kullan)|există deja|" +
            "hata|geçersiz|zorunlu|lütfen|fehler|ungültig|pflichtfeld|bitte|erreur|invalide|obligatoire|veuillez|" +
            "obligatorio|inválid|errore|błąd|wymagane|nieprawidł"

    /** What a site says when it did what it was asked, in the languages under test and in some others. */
    val DONE =
        Regex(
            "success|thank you|thanks|\\b(saved|sent|received|created|completed|confirmed|submitted|added|booked|done)\\b|" +
                "\\b(filed|placed|scheduled)\\b|\\bready\\b(?! in)|" +
                "\\b(been|successfully) (updated|changed|renamed|removed|deleted)\\b|yeniləndi|обновлен|" +
                "hazırdır|готов[аоы]?(?!\\p{L})|" +
                "uğur|təşəkkür|saxlanıldı|göndərildi|qəbul edildi|yaradıldı|tamamlandı|əlavə (edildi|olundu)|" +
                "успешн|спасибо|сохранен|отправлен|создан|добавлен|" +
                "efectuat|succes|mul[tț]umi|salvat|trimis|başarı|teşekkür|kaydedildi|erfolgreich|gespeichert|danke|" +
                "réussi|merci|enregistré|éxito|gracias|guardad|successo|grazie|sukces|zapisano",
            RegexOption.IGNORE_CASE,
        )

    /** What a page says to somebody who is signed in. */
    val SIGN_OUT = Regex("log ?out|sign ?out|log ?off|(?<!\\p{L})(çıxış|çıx|выйти|выход)(?!\\p{L})", RegexOption.IGNORE_CASE)
}
