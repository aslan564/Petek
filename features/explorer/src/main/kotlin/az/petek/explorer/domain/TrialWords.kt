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

package az.petek.explorer.domain

/** What a site says around the explorer's own trial records. */
object TrialWords {
    /** The whole name of a button that deletes the record it stands at. */
    val DELETE = Regex("delete|remove|sil|silmək|удалить|kaldır", RegexOption.IGNORE_CASE)

    /** Words of a message that turns a trial down. */
    val REFUSED: Set<String> =
        setOf(
            "error",
            "invalid",
            "required",
            "must",
            "cannot",
            "failed",
            "wrong",
            "not allowed",
            "xəta",
            "səhv",
            "tələb",
            "düzgün",
            "mütləq",
            "mümkün",
            "uğursuz",
            "boş",
            "icazə",
            "yanlış",
            "məcburi",
            "ошибка",
            "неверн",
            "некоррект",
            "недопустим",
            "обязат",
            "должен!",
            "должно!",
            "нельзя",
            "неправильн",
            "hata",
            "hatalı",
            "geçersiz",
            "zorunlu",
            "gerekli",
            "başarısız",
        )
}
