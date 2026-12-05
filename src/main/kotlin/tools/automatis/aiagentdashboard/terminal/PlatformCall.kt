package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.suspendCancellableCoroutine
import java.lang.invoke.MethodHandle
import java.lang.invoke.MethodHandleProxies
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.lang.invoke.VolatileCallSite
import java.lang.reflect.Method
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.Executor
import java.util.function.BooleanSupplier
import java.util.function.Supplier
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * A call of a method of the platform that runs with no class of the plugin on the stack, and that the platform can keep no plugin class
 * through.
 *
 * Why: the platform builds a terminal in the call that selects or creates its tab, on the stack of the caller, and its view ties its coroutine
 * to the tab with `cancelOnDispose`, which keeps a `Throwable` made at that moment in the tree of disposables for as long as the tab lives. The
 * backtrace of that `Throwable` holds the class of every frame. A call from the plugin puts its classes into the backtrace, so a tab that outlives
 * an update of the plugin keeps the old class loader in memory, and the IDE asks for a restart.
 *
 * How: the call is a [MethodHandle] bound to the platform method and to its arguments, and the event queue runs it through a JDK proxy of
 * `Supplier` or `Runnable` ([MethodHandleProxies]). The frames between the queue and the platform method are classes of the JDK and hidden
 * frames of the method handles, and the plugin is not among them. A Kotlin or Java lambda cannot do this: its body is a method of a class of the
 * plugin, and that method is a frame. The checks that the call makes before it ([onlyIf], [choose]) are plugin code too, but they return before
 * the call starts and are no longer on the stack then. The plugin goes on after the call from [inEventQueue] and [await], never inside it.
 *
 * The methods are found by name on a type of the platform, so the compiler does not check them: the tests resolve every call of the plugin
 * against the platform that they run on, and a test of the sources fails for a direct call of the methods that build a terminal.
 *
 * A call runs at most once. Afterwards, and when it is cancelled, it lets go of its arguments and checks, which are the objects of the plugin.
 */
internal class PlatformCall private constructor(
    private val handle: MethodHandle,
    private val resultType: Class<*>,
) {
    /** This call, then [next]. The result is the result of [next]. */
    fun then(next: PlatformCall): PlatformCall =
        PlatformCall(MethodHandles.foldArguments(next.handle, MethodHandles.dropReturn(handle)), next.resultType)

    /** This call, but only when [condition] says so at the moment of the call. The result is null otherwise. */
    fun onlyIf(condition: BooleanSupplier): PlatformCall =
        PlatformCall(MethodHandles.guardWithTest(test(condition), handle, NOTHING), resultType)

    /** A [Runnable] for a method of the platform that takes one, and that runs this call once, when the platform runs it. */
    fun asRunnable(): Runnable = MethodHandleProxies.asInterfaceInstance(Runnable::class.java, oneShot().first)

    /**
     * Runs this call on the event dispatch thread in a later turn of the event queue, with [modality]. The future completes with the result of
     * the call or with its failure. Cancelling the future before the turn comes drops the call.
     */
    fun inEventQueue(modality: ModalityState = ModalityState.defaultModalityState()): CompletableFuture<Any?> {
        val (invoker, release) = oneShot()
        @Suppress("UNCHECKED_CAST")
        val supplier = MethodHandleProxies.asInterfaceInstance(Supplier::class.java, invoker) as Supplier<Any?>
        val application = ApplicationManager.getApplication()
        val future = CompletableFuture.supplyAsync(supplier, Executor { application.invokeLater(it, modality) })
        // A call that was cancelled is never run, and the queue holds its task until its turn: this lets go of the call at once.
        future.whenComplete { _, _ -> release() }
        return future
    }

    /**
     * Runs this call as [inEventQueue] does and waits for it without blocking the thread. A failure of the call comes back as that failure. The
     * call is dropped when the caller is cancelled before its turn, and it is not stopped when it runs already.
     */
    suspend fun await(modality: ModalityState = ModalityState.defaultModalityState()): Any? {
        val future = inEventQueue(modality)
        return suspendCancellableCoroutine { continuation ->
            future.whenComplete { value, failure ->
                if (failure == null) continuation.resume(value) else continuation.resumeWithException(unwrapped(failure))
            }
            continuation.invokeOnCancellation { future.cancel(false) }
        }
    }

    /** Runs this call as [inEventQueue] does, for a caller that does not wait. A failure is logged with [what]. */
    fun runLater(
        what: String,
        modality: ModalityState = ModalityState.defaultModalityState(),
    ) {
        inEventQueue(modality).whenComplete { _, failure ->
            if (failure != null && failure !is java.util.concurrent.CancellationException) LOG.warn(what, unwrapped(failure))
        }
    }

    // The call as a handle that clears itself: after it ran, or when [release] is called, the handle is a call of nothing.
    private fun oneShot(): Pair<MethodHandle, () -> Unit> {
        val site = VolatileCallSite(NOTHING.type())
        val clear = MethodHandles.insertArguments(SET_TARGET.bindTo(site), 0, NOTHING)
        val cleanup =
            MethodHandles.dropArguments(
                MethodHandles.foldArguments(MethodHandles.identity(Any::class.java), clear),
                0,
                Throwable::class.java,
            )
        site.target = MethodHandles.tryFinally(handle, cleanup)
        return site.dynamicInvoker() to { site.target = NOTHING }
    }

    companion object {
        private val LOG = logger<PlatformCall>()
        private val LOOKUP = MethodHandles.publicLookup()
        private val CALL = MethodType.methodType(Any::class.java)

        // A call of nothing that has the type of every call.
        private val NOTHING: MethodHandle = MethodHandles.constant(Any::class.java, null)

        private val SET_TARGET: MethodHandle =
            LOOKUP.findVirtual(VolatileCallSite::class.java, "setTarget", MethodType.methodType(Void.TYPE, MethodHandle::class.java))

        /**
         * The call of the method [name] of [target], which [type] declares, with [args]. An argument that is a [PlatformCall] is made at the
         * moment of the call and its result is the argument. The method is the one of [type] with that name whose parameters take the arguments.
         */
        fun <T : Any> of(
            type: Class<T>,
            target: T,
            name: String,
            vararg args: Any?,
        ): PlatformCall {
            val method = method(type, name, args, static = false)
            return bound(method, LOOKUP.unreflect(method).bindTo(target), args)
        }

        /**
         * The call of the static method [name] of [type], with [args], which are taken as [of] takes them. For a method that the platform has as a
         * static method of an object, such as the functions of `ActionUtil`.
         */
        fun ofStatic(
            type: Class<*>,
            name: String,
            vararg args: Any?,
        ): PlatformCall {
            val method = method(type, name, args, static = true)
            return bound(method, LOOKUP.unreflect(method), args)
        }

        private fun bound(
            method: Method,
            start: MethodHandle,
            args: Array<out Any?>,
        ): PlatformCall {
            var handle = start
            // From the last argument to the first, so that the places of the arguments before it stay where they are.
            for (index in args.indices.reversed()) {
                val arg = args[index]
                handle =
                    if (arg is PlatformCall) {
                        MethodHandles.collectArguments(
                            handle,
                            index,
                            arg.handle.asType(MethodType.methodType(method.parameterTypes[index])),
                        )
                    } else {
                        MethodHandles.insertArguments(handle, index, arg)
                    }
            }
            return PlatformCall(handle.asType(CALL), method.returnType)
        }

        /** [yes] when [condition] says so at the moment of the call, [no] when it does not. */
        fun choose(
            condition: BooleanSupplier,
            yes: PlatformCall,
            no: PlatformCall,
        ): PlatformCall = PlatformCall(MethodHandles.guardWithTest(test(condition), yes.handle, no.handle), yes.resultType)

        private fun test(condition: BooleanSupplier): MethodHandle =
            LOOKUP
                .findVirtual(BooleanSupplier::class.java, "getAsBoolean", MethodType.methodType(Boolean::class.javaPrimitiveType))
                .bindTo(condition)

        private fun method(
            type: Class<*>,
            name: String,
            args: Array<out Any?>,
            static: Boolean,
        ): Method {
            val candidates =
                type.methods
                    .filter {
                        it.name == name && it.parameterCount == args.size && !it.isBridge &&
                            java.lang.reflect.Modifier
                                .isStatic(it.modifiers) == static && takes(it, args)
                    }.distinctBy { it.parameterTypes.toList() }
            return candidates.singleOrNull()
                ?: error("${type.name}.$name with ${args.size} arguments: ${candidates.size} methods fit the arguments, one is needed")
        }

        private fun takes(
            method: Method,
            args: Array<out Any?>,
        ): Boolean =
            method.parameterTypes.indices.all { index ->
                val parameter = MethodType.methodType(method.parameterTypes[index]).wrap().returnType()
                when (val arg = args[index]) {
                    null -> !method.parameterTypes[index].isPrimitive
                    is PlatformCall -> parameter.isAssignableFrom(MethodType.methodType(arg.resultType).wrap().returnType())
                    else -> parameter.isInstance(arg)
                }
            }

        private fun unwrapped(failure: Throwable): Throwable = if (failure is CompletionException) failure.cause ?: failure else failure
    }
}
