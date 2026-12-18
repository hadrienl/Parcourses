package fr.parcourses.app

import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestRule

/**
 * Règle des tests qui composent toute l'app : [close] (la base) passe après [compose], une fois l'app démontée et son
 * activité détruite. Un `@After` passait avant : la règle Compose l'englobe, l'app vivait encore et ses écrans
 * interrogeaient une base fermée (« Connection pool is closed », instable selon l'instant).
 */
internal fun closeAfterCompose(
    compose: TestRule,
    close: () -> Unit,
): RuleChain = RuleChain.outerRule(Closing(close)).around(compose)

private class Closing(
    private val close: () -> Unit,
) : ExternalResource() {
    override fun after() = close()
}
