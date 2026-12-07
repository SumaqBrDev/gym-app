package com.stratai.gym.saas

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.sql.Connection
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean

/** How many statements the application prepared since the process started; tests compare the counts before and after a call. */
object StatementCounter {
    private val statements = AtomicInteger()

    val count: Int get() = statements.get()

    internal fun record() {
        statements.incrementAndGet()
    }

    /** The statements [block] prepared. Statements of other threads count too, so compare the least of a few runs. */
    fun during(block: () -> Unit): Int {
        val before = count
        block()
        return count - before
    }
}

/**
 * Wraps the application DataSource so every statement a connection prepares is counted by [StatementCounter]. It is how a
 * test proves a request issues the same number of statements whatever the number of rows it reads (no N+1).
 */
@TestConfiguration(proxyBeanMethods = false)
class StatementCountingConfiguration {

    companion object {
        @Bean
        @JvmStatic
        fun statementCountingPostProcessor() = object : BeanPostProcessor {
            override fun postProcessAfterInitialization(bean: Any, beanName: String): Any =
                if (bean is DataSource) counting(bean) else bean
        }

        private fun counting(dataSource: DataSource): DataSource = proxy(DataSource::class.java, dataSource) { method, result ->
            if (method == "getConnection") countingConnection(result as Connection) else result
        }

        private fun countingConnection(connection: Connection): Connection = proxy(Connection::class.java, connection) { method, result ->
            if (method == "prepareStatement" || method == "createStatement" || method == "prepareCall") StatementCounter.record()
            result
        }

        private fun <T : Any> proxy(type: Class<T>, target: T, after: (String, Any?) -> Any?): T = type.cast(
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
                try {
                    after(method.name, method.invoke(target, *(args ?: emptyArray())))
                } catch (failure: InvocationTargetException) {
                    throw failure.targetException
                }
            },
        )
    }
}
