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

package az.petek.core.model

import java.net.URI

/** Links read the way a browser reads them (RFC 3986, section 5.2). */
object WebAddresses {
    /**
     * [link] as seen from the page [base]. [URI.resolve] follows the older RFC 2396: a link that is only a question
     * (`?state=closed` on `/milestone/3`) loses the page's last segment there and opens `/milestone/?state=closed`.
     */
    fun resolve(
        base: URI,
        link: URI,
    ): URI {
        val onlyAsks = link.scheme == null && link.rawAuthority == null && link.rawPath.isNullOrEmpty() && link.rawQuery != null
        if (!onlyAsks || base.isOpaque) return base.resolve(link)
        val page = base.toString().substringBefore('#').substringBefore('?')
        return URI(page + link)
    }
}
