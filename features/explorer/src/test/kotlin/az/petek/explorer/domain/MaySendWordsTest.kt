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

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class MaySendWordsTest {
    @Test
    fun `what adds something beside a thing, or puts it in the own cart, may be pressed`() {
        val own =
            listOf("Add comment", "Şərh yaz", "Şərh əlavə et", "Ответить", "Yorum ekle", "Submit", "Save", "Add item", "Dosya ekle") +
                listOf("Add to cart", "Add to my wishlist", "Səbətə əlavə et", "Добавить в корзину", "Добавить в избранное") +
                listOf("Sepete ekle", "Favorilere ekle", "Отправить", "Göndər", "Gönder", "Yazıl", "Send message") +
                listOf("Üye ekle", "Medya ekle", "Kampanya ekle", "Kateqoriya əlavə et", "Hədiyyə əlavə et", "Rezervasiya göndər") +
                listOf("Send message to seller", "Add to calendar", "Add to shopping cart", "Добавить в календарь", "Sign up") +
                listOf("İstək siyahısına əlavə et", "Reserve Now", "Rezerv et", "Bron et", "Забронировать", "Rezervasyon yap") +
                listOf("Rezervasiya et", "Bronla", "Rezerve et")
        for (button in own) {
            withClue(button) { MaySend.mayChangeTheThing(ActionKind.CREATE, "/requests/{id}", button) shouldBe false }
        }
    }

    @Test
    fun `what moves the thing somewhere may not, also in capitals`() {
        val closes =
            listOf("Reply and close", "Submit as solved", "Göndər və bağla", "Ответить и закрыть", "Yanıtla ve kapat") +
                listOf("Submit for approval", "Send back", "Təsdiqə göndər", "Geri göndər", "Отправить обратно", "Geri gönder") +
                listOf("Bloklananlara əlavə et", "Yasaklılara ekle", "Add to banned")
        for (button in closes +
            listOf(
                "Send to bin",
                "ARXİVƏ GÖNDƏR",
                "ОТПРАВИТЬ В КОРЗИНУ",
                "Add to blacklist",
                "Çöpe gönder",
                "Check out",
                "Unreserve",
                "Reserve and pay",
                "Book & pay now",
                "Submit payment",
                "Reserve and buy",
                "Забронировать и оплатить",
                "Rezerv et və ödə",
                "Release reservation",
                "Mark as reserved",
            )) {
            withClue(button) { MaySend.mayChangeTheThing(ActionKind.CREATE, "/requests/{id}", button) shouldBe true }
        }
    }
}
