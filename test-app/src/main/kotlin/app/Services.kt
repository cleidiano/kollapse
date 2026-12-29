package app

import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.instrumentation.annotations.SpanAttribute
import io.opentelemetry.instrumentation.annotations.WithSpan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@WithSpan("child")
suspend fun child() {
    delay(1)
}

@JvmInline
value class Id(val value: String)

interface Greeter {
    @WithSpan
    suspend fun greet(): String {
        delay(1)
        return "hi"
    }
}

class DefaultGreeter : Greeter

open class Service {
    @WithSpan("custom-name")
    open suspend fun named(@SpanAttribute("user.id") user: String): String {
        delay(1)
        return user
    }

    @WithSpan
    open suspend fun unnamed() {
        delay(1)
    }

    @WithSpan
    open suspend fun noSuspension() = 1

    @WithSpan
    open suspend fun overloaded(x: Int) {
        delay(1)
    }

    open suspend fun overloaded(x: String) {
        delay(1)
    }

    @WithSpan(kind = SpanKind.CLIENT)
    open suspend fun client() {
        delay(1)
    }

    @WithSpan(inheritContext = false)
    open suspend fun detached() {
        delay(1)
    }

    @WithSpan
    open suspend fun parent() {
        child()
        withContext(Dispatchers.IO) { child() }
        withContext(Dispatchers.Default) { child() }
        child()
    }

    @WithSpan
    open suspend fun failing(): Unit {
        delay(1)
        error("boom")
    }

    @WithSpan
    open suspend fun failingImmediately(): Unit = error("boom")

    @WithSpan
    open suspend fun cancelled() {
        delay(60_000)
    }

    @WithSpan
    internal open suspend fun internalFun() {
        delay(1)
    }

    suspend fun callProtected() = protectedFun()

    @WithSpan
    protected open suspend fun protectedFun() {
        delay(1)
    }

    @WithSpan
    open suspend fun valueClass(id: Id): Id {
        delay(1)
        return id
    }

    @WithSpan
    suspend fun finalSuspend() {
        delay(1)
    }

    @WithSpan
    open fun plain() = 1

    open class Nested {
        @WithSpan
        open suspend fun nested() {
            delay(1)
        }
    }
}

@WithSpan("resumed")
fun resumed(@SpanAttribute("same.thread") sameThread: String) = Unit

/** Corpo em tail call: nem o delegador nem o $suspendImpl têm máquina de estados. */
open class TailCall {
    @WithSpan
    open suspend fun io(): Unit = withContext(Dispatchers.IO) { delay(5) }
}

/** Funções final com máquina de estados, sem relação com a extensão. */
class Final {
    @WithSpan
    suspend fun parent() {
        child()
        withContext(Dispatchers.IO) { child() }
        withContext(Dispatchers.Default) { child() }
        child()
    }
}

open class GenericService<T> {
    @WithSpan
    open suspend fun generic(value: T): T {
        delay(1)
        return value
    }
}

open class Base {
    @WithSpan("base")
    open suspend fun inherited() {
        delay(1)
    }
}

class Derived : Base() {
    @WithSpan("derived")
    override suspend fun inherited() = super.inherited()
}

open class RetransformTarget {
    @WithSpan
    open suspend fun target() {
        delay(1)
    }
}
