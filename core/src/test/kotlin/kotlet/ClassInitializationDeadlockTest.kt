package kotlet

import kotlet.RouteHelpers.RouteMatchResult
import kotlet.selector.EvaluationResult
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.relativeTo
import kotlin.io.path.toPath
import kotlin.io.path.walk
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * If the static initializer of a type touches its own subtype, two threads that use the type and the subtype
 * for the first time at the same moment wait for each other forever.
 *
 * A class is initialized once per class loader, so every iteration loads the classes with a new isolated loader
 * and initializes the base type and all its subtypes concurrently.
 */
class ClassInitializationDeadlockTest {

    @Test
    fun `RouteMatchResult can be initialized concurrently`() {
        assertNoInitializationDeadlock(RouteMatchResult::class.java)
    }

    @Test
    fun `EvaluationResult can be initialized concurrently`() {
        assertNoInitializationDeadlock(EvaluationResult::class.java)
    }

    @Test
    fun `ErrorsHandler can be initialized concurrently`() {
        assertNoInitializationDeadlock(ErrorsHandler::class.java)
    }

    private fun assertNoInitializationDeadlock(baseType: Class<*>) {
        val subtypes = findSubtypes(baseType)
        assertTrue(subtypes.isNotEmpty(), "No subtypes of ${baseType.name} found")
        val classNames = subtypes + baseType.name

        repeat(ITERATIONS) { iteration ->
            URLClassLoader(CLASSPATH, ClassLoader.getPlatformClassLoader()).use { loader ->
                initializeConcurrently(loader, classNames, iteration)
            }
        }
    }

    private fun initializeConcurrently(loader: ClassLoader, classNames: List<String>, iteration: Int) {
        // Load classes in advance without initialization, so that threads race for the initialization only
        classNames.forEach { Class.forName(it, false, loader) }

        val names = List(THREADS_PER_CLASS) { classNames }.flatten()
        val barrier = CyclicBarrier(names.size)
        val finished = CountDownLatch(names.size)
        val error = AtomicReference<Throwable>()

        val threads = names.map { name ->
            // Daemon threads: deadlocked ones can't be interrupted and must not keep the JVM alive
            thread(isDaemon = true, name = "init $name") {
                try {
                    barrier.await()
                    // The same initialization as on the first instantiation or the first access to an object
                    Class.forName(name, true, loader)
                } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
                    error.compareAndSet(null, e)
                } finally {
                    finished.countDown()
                }
            }
        }

        if (!finished.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            val stuck = threads.filter { it.isAlive }.joinToString("\n") { thread ->
                thread.name + thread.stackTrace.joinToString("") { "\n    at $it" }
            }
            fail("Class initialization deadlock on iteration $iteration, stuck threads:\n$stuck")
        }
        error.get()?.let { throw it }
    }

    @OptIn(ExperimentalPathApi::class)
    private fun findSubtypes(baseType: Class<*>): List<String> {
        val root = locationOf(baseType).toURI().toPath()
        return root.walk()
            .filter { it.extension == "class" }
            .map { classNameOf(it.relativeTo(root)) }
            .filter { it != baseType.name && baseType.isAssignableFrom(Class.forName(it, false, baseType.classLoader)) }
            .toList()
    }

    private fun classNameOf(classFile: Path): String {
        return classFile.invariantSeparatorsPathString.removeSuffix(".class").replace('/', '.')
    }

    private companion object {
        const val ITERATIONS = 100
        const val THREADS_PER_CLASS = 2
        const val TIMEOUT_SECONDS = 5L

        // kotlet-core, kotlin-stdlib and jakarta.servlet-api
        val CLASSPATH: Array<URL> = listOf(
            RouteMatchResult::class.java,
            Unit::class.java,
            jakarta.servlet.http.HttpServletRequest::class.java,
        ).map(::locationOf).toTypedArray()

        fun locationOf(type: Class<*>): URL = type.protectionDomain.codeSource.location
    }
}
