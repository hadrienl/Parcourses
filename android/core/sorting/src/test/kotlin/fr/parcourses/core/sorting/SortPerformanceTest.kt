package fr.parcourses.core.sorting

import fr.parcourses.core.model.SortInput
import fr.parcourses.core.model.SortOutput
import fr.parcourses.core.model.SortStart
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.lang.management.ManagementFactory
import java.lang.management.ThreadMXBean
import java.util.PriorityQueue

class SortPerformanceTest {
    // Budget #10 §5 : 80 articles et 3 000 arêtes sous 20 ms sur la JVM, objectif 5 ms. Une machine de CI peut être
    // plusieurs fois plus lente (#242) : la durée du tri est rapportée à celle d'un calcul de référence, mesuré en
    // alternance avec lui, donc ralenti autant que lui. Chaque limite vaut environ cinq fois le rapport mesuré : un tri
    // dix fois plus lent la dépasse partout.
    // Les millisecondes sont affichées pour suivre l'objectif. La mesure sur appareil est celle de :baselineprofile
    // (ShoppingBenchmark, A12).
    @Test
    fun sharedVectorsWithinBudget() {
        for (id in listOf("031-large-80-items-partial-graph", "032-large-80-items-recompute-with-previous")) {
            val vector = SortVectors.byId(id)
            assertEquals(SyntheticStore.ITEMS, vector.input.items.size)
            assertEquals(vector.expected, sortItems(vector.input))
            assertWithinReference(id, maxRatio = 0.4) { sortItems(vector.input) }
        }
    }

    // Budget #10 : presque toutes les paires des 80 produits de la liste sont reliées.
    @Test
    fun denseGraphWithinBudget() {
        val input = SyntheticStore.input(products = SyntheticStore.ITEMS)
        assertSyntheticOutput(input, DENSE_COST, DENSE_HEAD)
        assertWithinReference("dense-80-produits", maxRatio = 2.2) { sortItems(input) }
    }

    // #30 : magasin de 400 produits, 3 000 arêtes, 80 articles. Premier tri d'une visite, sans précalcul : les
    // Dijkstra parcourent aussi les produits absents de la liste.
    @Test
    fun largeStoreFirstSortWithinBudget() {
        val input = SyntheticStore.input(products = SyntheticStore.STORE_PRODUCTS)
        assertSyntheticOutput(input, STORE_COST, STORE_HEAD)
        assertWithinReference("magasin-400-produits, premier tri", maxRatio = 3.6) { sortItems(input) }
    }

    // #30 : recalcul après une coche avec le magasin préparé ; les distances viennent du cache.
    @Test
    fun largeStoreRecomputeWithinBudget() {
        val input = SyntheticStore.input(products = SyntheticStore.STORE_PRODUCTS)
        val prepared = PreparedStore(requireNotNull(input.snapshot), input.params)
        val first = sortItems(input, prepared)
        val checked = input.items.first { it.id == first.order.first() }
        val recompute =
            input.copy(
                items = input.items - checked,
                start = SortStart.Product(requireNotNull(checked.productId)),
                previousOrder = first.order.drop(1),
            )
        assertEquals(sortItems(recompute), sortItems(recompute, prepared))
        assertWithinReference(
            "magasin-400-produits, recalcul préparé",
            maxRatio = 0.07,
        ) { sortItems(recompute, prepared) }
    }

    // Même coût et même début d'ordre qu'iOS (PerformanceTests.swift) sur le même graphe.
    private fun assertSyntheticOutput(
        input: SortInput,
        cost: Long,
        head: List<String>,
    ) {
        assertEquals(SyntheticStore.EDGES, input.snapshot?.edges?.size)
        val output = sortItems(input)
        assertEquals(SortOutput.Mode.Learned, output.mode)
        assertEquals(input.items.map { it.id }.sorted(), output.order.sorted())
        assertEquals(cost, output.cost)
        assertEquals(head, output.order.take(head.size))
    }

    /**
     * Le tri coûte au plus [maxRatio] fois le calcul de référence. Une série trop lente est remesurée : un à-coup de la
     * machine passe, une vraie régression dépasse la limite à chaque série.
     */
    private fun assertWithinReference(
        name: String,
        maxRatio: Double,
        sort: () -> SortOutput,
    ) {
        repeat(WARMUP) {
            sort()
            ReferenceWork.run()
        }
        val ratios = mutableListOf<Double>()
        repeat(SERIES) {
            val sorts = LongArray(RUNS)
            val references = LongArray(RUNS)
            repeat(RUNS) { run ->
                references[run] = cpuTime { ReferenceWork.run() }
                sorts[run] = cpuTime { sort() }
            }
            val ratio = sorts.min().toDouble() / references.min()
            val medianMs = sorts.sorted()[RUNS / 2] / NANOS_PER_MS
            println("sortItems $name : min ${sorts.min() / NANOS_PER_MS} ms, médiane $medianMs ms")
            println("  référence ${references.min() / NANOS_PER_MS} ms, rapport $ratio (limite $maxRatio)")
            if (ratio < maxRatio) return
            ratios += ratio
        }
        fail("$name : $ratios fois le calcul de référence, limite $maxRatio")
    }

    /** Temps de calcul du fil de test : l'attente du processeur, sur une machine chargée, n'y entre pas. */
    private inline fun cpuTime(work: () -> Unit): Long {
        val start = threads.currentThreadCpuTime
        work()
        return threads.currentThreadCpuTime - start
    }

    /**
     * Calcul de référence, indépendant du code de tri : ne pas l'optimiser ni le modifier sans remesurer les limites.
     * Même genre de travail que le tri (plus courts chemins, tables et file de priorité) sur le graphe du magasin.
     */
    private object ReferenceWork {
        private val neighbors: Map<String, List<Pair<String, Long>>> =
            requireNotNull(SyntheticStore.input(SyntheticStore.STORE_PRODUCTS).snapshot)
                .edges
                .flatMap { listOf(it.a to (it.b to it.weightQ), it.b to (it.a to it.weightQ)) }
                .groupBy({ it.first }, { it.second })

        /** Rendu et vérifié : la JVM ne peut pas supprimer le calcul. */
        fun run() {
            var total = 0L
            repeat(SOURCES) { total += distancesFrom(SyntheticStore.productId(it)).values.sum() }
            check(total > 0)
        }

        private fun distancesFrom(source: String): Map<String, Long> {
            val distances = HashMap<String, Long>()
            val queue = PriorityQueue<Pair<String, Long>>(compareBy { it.second })
            queue.add(source to 0L)
            while (true) {
                val (product, distance) = queue.poll() ?: return distances
                if (distances.putIfAbsent(product, distance) != null) continue
                for ((next, weight) in neighbors[product].orEmpty()) {
                    if (next !in distances) queue.add(next to distance + weight)
                }
            }
        }

        private const val SOURCES = 20
    }

    private companion object {
        const val WARMUP = 50
        const val RUNS = 21
        const val NANOS_PER_MS = 1_000_000.0
        const val SERIES = 5
        val threads: ThreadMXBean = ManagementFactory.getThreadMXBean()
        const val DENSE_COST = 13_683L
        val DENSE_HEAD = listOf("i-7", "i-78", "i-13", "i-76", "i-58")
        const val STORE_COST = 22_848L
        val STORE_HEAD = listOf("i-13", "i-57", "i-70", "i-49", "i-17")
    }
}
