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

package az.petek.app.logging

import az.petek.core.security.SensitiveText
import ch.qos.logback.classic.pattern.MessageConverter
import ch.qos.logback.classic.spi.ILoggingEvent

/**
 * `%maskedMsg` in `logback.xml`: the log message with link tokens masked ([SensitiveText]), as in the evidence and the
 * reports, so a tester's log shared in a bug report carries no sign-in or reset token.
 */
class MaskedMessageConverter : MessageConverter() {
    override fun convert(event: ILoggingEvent): String = SensitiveText.scrub(super.convert(event))
}
