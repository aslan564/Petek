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

package az.petek.browser.testing

import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.PageSnapshot
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Proxy
import java.lang.reflect.Type
import java.lang.reflect.WildcardType
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Calls every method of [BrowserSession] on a session that stands around another one, and tells what reached the other one.
 * A method with a default is easily forgotten in such a session: nothing fails, the call just does nothing. A test on this
 * fails for a method added later until somebody has said what the session does with it.
 */
object EveryCall {
    /** What one call did: the methods the session underneath was asked for, and why the call was refused. */
    class Told(
        val reached: List<String>,
        val failure: Throwable?,
    )

    /** By method, or [only] one; [wrap] stands the session under test around the given one, whose page is at [url]. */
    fun through(
        only: String? = null,
        url: String = "https://site.test/",
        wrap: (BrowserSession) -> BrowserSession,
    ): Map<String, Told> =
        methods().filter { only == null || it.plainName() == only }.associate { method ->
            val reached = mutableListOf<String>()
            val inner =
                Proxy.newProxyInstance(javaClass.classLoader, arrayOf(BrowserSession::class.java)) { _, asked, _ ->
                    reached += asked.plainName()
                    if (asked.plainName() == "currentUrl") url else sample(asked.answerType())
                } as BrowserSession
            val session = wrap(inner)
            val given = method.genericParameterTypes.map { if (it.isContinuation()) Ignored else sample(it) }
            val failure =
                try {
                    method.invoke(session, *given.toTypedArray())
                    null
                } catch (e: InvocationTargetException) {
                    e.targetException
                }
            method.plainName() to Told(reached, failure)
        }

    private fun methods(): List<Method> =
        BrowserSession::class.java.methods.filter {
            !Modifier.isStatic(it.modifiers) && !it.isSynthetic &&
                it.declaringClass != Any::class.java
        }

    /** Without what the compiler adds for a parameter of an inline class (`waitForText-exY8QGI`). */
    private fun Method.plainName(): String = name.substringBefore('-')

    private object Ignored : Continuation<Any?> {
        override val context = EmptyCoroutineContext

        override fun resumeWith(result: Result<Any?>) = Unit
    }

    private fun Type.isContinuation(): Boolean = this is ParameterizedType && rawType == Continuation::class.java

    /** What the method answers; a suspending one says it in its continuation. */
    private fun Method.answerType(): Type {
        val last = genericParameterTypes.lastOrNull()?.takeIf { it.isContinuation() } as? ParameterizedType ?: return genericReturnType
        return last.actualTypeArguments.first().let { (it as? WildcardType)?.lowerBounds?.firstOrNull() ?: it }
    }

    private fun sample(type: Type): Any? =
        when ((type as? ParameterizedType)?.rawType ?: type) {
            String::class.java -> "/x"
            Int::class.java, Int::class.javaObjectType -> 1
            Long::class.java -> 1L
            Boolean::class.java, Boolean::class.javaObjectType -> true
            List::class.java -> emptyList<Any>()
            Set::class.java -> emptySet<Any>()
            Unit::class.java -> Unit
            PageSnapshot::class.java -> PageSnapshot("/x", "", emptyList(), "")
            Function1::class.java -> { _: Any? -> false }
            else -> null
        }
}
