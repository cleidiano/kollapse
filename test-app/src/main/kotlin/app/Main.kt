package app

import io.opentelemetry.instrumentation.annotations.WithSpan
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Cada cenário roda sob um span raiz "scenario:<nome>", que separa os traces. */
@WithSpan
fun scenario(@io.opentelemetry.instrumentation.annotations.SpanAttribute("scenario") name: String, block: suspend () -> Unit) {
    runBlocking {
        try {
            block()
        } catch (e: IllegalStateException) {
            check(e.message == "boom")
        }
    }
}

fun main(args: Array<String>) {
    val service = Service()
    scenario("named") { check(service.named("42") == "42") }
    scenario("unnamed") { service.unnamed() }
    scenario("noSuspension") { service.noSuspension() }
    scenario("overloaded") { service.overloaded(1) }
    scenario("overloadedOther") { service.overloaded("a") }
    scenario("client") { service.client() }
    scenario("detached") { service.detached() }
    scenario("parent") { service.parent() }
    scenario("tailCallIo") {
        val before = Thread.currentThread()
        TailCall().io()
        resumed((Thread.currentThread() == before).toString())
    }
    scenario("finalParent") { Final().parent() }
    scenario("failing") { service.failing() }
    scenario("failingImmediately") { service.failingImmediately() }
    scenario("cancelled") {
        kotlinx.coroutines.coroutineScope {
            val job = launch { service.cancelled() }
            delay(50)
            job.cancelAndJoin()
        }
    }
    scenario("internal") { service.internalFun() }
    scenario("protected") { service.callProtected() }
    scenario("valueClass") { check(service.valueClass(Id("a")) == Id("a")) }
    scenario("finalSuspend") { service.finalSuspend() }
    scenario("plain") { service.plain() }
    scenario("java") { JavaService().hello() }
    scenario("nested") { Service.Nested().nested() }
    scenario("generic") { GenericService<String>().generic("a") }
    scenario("inherited") { Derived().inherited() }
    scenario("interfaceDefault") { DefaultGreeter().greet() }

    if (args.contains("retransform")) {
        val target = RetransformTarget()
        scenario("beforeRetransform") { target.target() }
        RetransformAgent.retransform(RetransformTarget::class.java)
        scenario("afterRetransform") { target.target() }
    }
}
