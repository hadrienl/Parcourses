package fr.parcourses.app

/** Liste d'ingrédients : une seule ligne illisible refuse toute la recette. */
internal class RecipePhotoIngredients private constructor(
    val measured: List<RecipePhotoResult.Ingredient>,
    val unmeasured: List<String>,
) {
    @Suppress("TooManyFunctions")
    companion object {
        private const val MAX_NAME = 200
        private const val MAX_SINGULAR = 12.0
        private const val MAX_COUNT = 100.0
        private const val MAX_VALUE = 1_000_000.0
        const val ROW = 0.4
        const val MISSING = 1.5
        private const val COLUMN = 0.3
        private const val PRECISION = 1000.0

        // Cuillères rases de cuisine.
        private const val TABLESPOON = 15.0
        private const val TEASPOON = 5.0

        private val ingredientPattern =
            Regex(
                """(\d+/\d+|\d+(?:[,.]\d+)?|[¼½¾])\s*(?:(?:(kgs?|kilos?|kilogrammes?|g|grs?|grammes?|ml|""" +
                    """millilitres?|cl|centilitres?|l|litres?|pieces?)|(?:c\.? ?a\.? ?|c\.? ?|""" +
                    """cuil(?:l?\.|l?|lere?s?|leree?s?) ?a ?)(s\.?|c\.?|soupe|cafe)(?: rases?)?)\.?\s+|""" +
                    """\s+)(.+)""",
            )
        private val namePrefix = Regex("""(?i)^(?:de\s+|d['’])""")

        // « 3 à 4 », « 2 x 400 g », « 1.500 » : plage ou quantité composée, jamais réduite à son premier nombre.
        private val range = Regex("""^(?:a|ou|et|x|soit|bombee?s?|pleines?|rases?)(?![a-z])""")
        private val thousands = Regex("""[1-9]\d*\.\d{3}""")

        // Sans unité reconnue, ces débuts disent qu'elle a été perdue (« 200 de farine », « 2 c. de sucre »).
        private val lostUnit =
            Regex(
                """^(?:d'|(?!os(?!\p{L}))\p{L}{1,2}(?!\p{L})|(?:farine|sucre|lait|beurre|huile|creme|eau|ri""" +
                    """z|sel|poivre|semoule|levure|miel|vin|parmesan|gruyere|""" +
                    """emmental|chocolat|fecule|cacao)(?![a-z])|""" +
                    """(?:cas|cac|cuil[a-z]*|decilitres?|dcl|liv""" +
                    """res?|demi[a-z]*|quarts?|tiers)(?![a-z]))""",
            )
        private val bullet = Regex("""^[•·–▪◦+-]\s*""")
        private val subtitle =
            Regex("""(?!.* et (?:une? |du |de la |de l'|des |quelques ))pour (?:la |le |les |l')[^\d:,]{1,40}:?""")
        private val openEnd =
            Regex(
                """(?:^|[ '])(?:en|de|d'|du|des|a|au|aux|et|ou|avec|sans|pour|sur|la|le|les|l'|un|une|puis|""" +
                    """dans|que|qui|env\.?|environ|,|\d+)$""",
            )
        private val continuation =
            Regex(
                """^(?:\(|(?:en|a|au|aux|pour|sans|env|environ|soit|tres|bien|non|""" +
                    """avec(?= (?:la |le |les |leurs? |sa |ses |son |l'))|(?:(?:et|ou) )?(?:""" +
                    """(?:coup|eminc|hach|rap|pel|epluch|cisel|concass|""" +
                    """ecras|fum|degerm|denoyaut|epepin|effeuill|emiett|""" +
                    """press|sech|lav|egoutt|taill|grill|tamis)ee?s?|fondue?s?|battue?s?|cuite?s?""" +
                    """)(?! d(?:e |u |es |'))|""" +
                    """(?:noir|blanc|blanche|rouge|vert|verte|jaune|frais|fraiche|e""" +
                    """ntier|entiere|liquide|epais|epaisse|doux|douce|demi-sel)s?""" +
                    """(?: (?:noir|blanc|blanche|rouge|vert|verte|jaune|frais""" +
                    """|fraiche|entier|entiere|liquide|epais|epaisse|doux|douce|demi-sel)s?)*(?=\s*(?:\(|a \d|$)))""" +
                    """(?![a-z]))""",
            )
        private val flour = Regex("""type \d+$""")
        private val spices = Regex("""(?:^|\s)(?:quatre|cinq)[ -]epices""")
        private val several =
            Regex(
                """^(?!(?:lardons|pois|petits pois|raisins|pignons|capres|""" +
                    """lentilles|amandes|noisettes|mais)(?!\p{L}))\S*[sx](?!\p{L})""",
            )
        private val clauses = Regex(""",\s*| et """)
        private val splits =
            Regex("""(?:^|\s)en (?:une?|deux|trois|quatre|cinq|six|sept|huit|neuf|dix|douze)(?![a-z])""")

        // « piment » puis « d'Espelette » : un nom propre n'est pas un ingrédient dont la quantité manque.
        private val origin = Regex("""^d['’]\p{Lu}""")
        private val number = Regex("""^\p{N}""")
        private val plural = Regex("""^\S+\s*(?!(?:gros|cs|ananas|radis|jus)(?!\p{L}))\p{L}+s(?!\p{L})""")
        private val ambiguous =
            Regex(
                "^(?:\\d{2,}(?:[,.]\\d+)?\\s*c\\.?\\s?c|" +
                    "[1-9]\\d*,\\d{3}\\s*(?:grs?|g|grammes?|ml|millilitres?|cl|centilitres?))(?![a-z])",
            )
        private val largeFraction = Regex("""^(?:[23]/[34]\s*(?:l|litre)|3/4\s*(?:kg|kilo))(?![a-z])""")
        private val brackets = Regex("""\([^)\]}]*[)\]}]?""")
        private val sizes =
            Regex("""\d+(?:[.,]\d+)?\s*(?:(?:a|ou|x|-)\s*\d+(?:[.,]\d+)?\s*)?(?:cm|mm|%|°)""")
        private val details =
            Regex("""(?:^|\s)(?:en|de|a|type|n°)\s\d+(?:[.,]\d+)?(?:\s*(?:kg|gr?|[mcd]?l))?(?![a-z0-9])""")

        // « soo g de farine » : l'unité reste quand le nombre est mal lu.
        private val otherQuantity =
            Regex(
                """(?:^|\s)(?:[\d¼½¾]|(?:kg|gr?|[mcd]?l|c\.? ?(?:a|s|c)\.?|une?|deux|trois|quatre|cinq|six|""" +
                    """sept|huit|neuf|dix|douze|et demie?|quarts? de|tiers de|\+)(?:\s|$))""",
            )
        private val openQuantity =
            Regex("""(?:quelques |un peu d(?:e |u |')|(?:le )?(?:jus|zeste) d'une? )[^\d]{2,80}""")
        private val separators = Regex("""\s*(?:[,.;+&]| et )\s*""")
        private val seasoning =
            Regex(
                """(?:(?:gros |fleur de )?sel(?: fin| de mer| de guerande)?|""" +
                    """poivre(?: noir| blanc)?(?: du moulin| moulu)?|(?:noix de )?muscade|piment d'espelette|thym|""" +
                    """laurier|herbes de provence|huile(?: d'olive)?|persil(?: plat| frise)?|ciboulette|""" +
                    """basilic|coriandre|menthe|""" +
                    """paprika|cumin|curry|cannelle)""",
            )
        private val units =
            mapOf(
                "kg" to "KGM",
                "kilo" to "KGM",
                "kilogramme" to "KGM",
                "g" to "GRM",
                "gr" to "GRM",
                "gramme" to "GRM",
                "ml" to "MLT",
                "millilitre" to "MLT",
                "cl" to "CLT",
                "centilitre" to "CLT",
                "l" to "LTR",
                "litre" to "LTR",
                "piece" to "C62",
            )
        private val fractions = mapOf("¼" to 0.25, "½" to 0.5, "¾" to 0.75)

        fun read(
            source: List<RecipePhotoLine>,
            unit: Double,
            servings: Int,
        ): RecipePhotoIngredients? {
            val columns = columns(source, unit).map { entries(it, unit) }
            val entries = columns.filterNotNull().flatten()
            val measured = entries.associateWith { ingredient(it, servings) }
            return if (null in columns || entries.any { measured[it] == null && !isUnmeasured(it) }) {
                null
            } else {
                RecipePhotoIngredients(
                    entries.mapNotNull { measured[it] },
                    entries.filter { measured[it] == null }.map { it.replaceFirstChar(Char::lowercase) },
                )
            }
        }

        /** Colonnes de gauche à droite, séparées par un blanc vertical continu. */
        fun columns(
            source: List<RecipePhotoLine>,
            unit: Double,
        ): List<List<RecipePhotoLine>> {
            val columns = mutableListOf<MutableList<RecipePhotoLine>>()
            var right = Double.NEGATIVE_INFINITY
            for (line in source.sortedBy { it.x }) {
                if (line.x > right + unit * COLUMN) columns += mutableListOf<RecipePhotoLine>()
                columns.last() += line
                right = maxOf(right, line.right)
            }
            return columns.map { column -> column.sortedBy { it.y } }
        }

        /** Lignes d'une colonne, suites rattachées ; `null` si une ligne manque. */
        private fun entries(
            column: List<RecipePhotoLine>,
            unit: Double,
        ): List<String>? {
            val gaps = column.zipWithNext { above, line -> line.y - above.y }
            val usual = gaps.median()
            // Deux textes sur une rangée : colonnes mal séparées. Un blanc d'une ligne : une ligne n'a pas été lue.
            val complete =
                gaps.withIndex().all { (index, gap) ->
                    gap > unit * ROW && (gap < usual * MISSING || isSubtitle(column[index + 1].text))
                }
            val entries = mutableListOf<String>()
            for (line in column) {
                val text = line.text.replace(bullet, "")
                val open = entries.lastOrNull()?.folded()?.let(::isOpen) == true
                when {
                    isSubtitle(text, first = entries.isEmpty()) -> {
                        Unit
                    }

                    // « coupé en » puis « 8 morceaux » : ce nombre n'est pas une quantité.
                    open && number.containsMatchIn(text) -> {
                        return null
                    }

                    entries.isNotEmpty() && prolongs(text, entries.last(), open) -> {
                        entries[entries.lastIndex] = joined(entries.last(), text)
                    }

                    else -> {
                        entries += text
                    }
                }
            }
            // « 1 bouquet de » : la fin n'a pas été lue.
            val cut = entries.any { isOpen(it.folded()) && !it.endsWith(",") }
            return entries.takeIf { complete && !cut && column.none(RecipePhotoLine::doubtful) }
        }

        private fun prolongs(
            text: String,
            above: String,
            open: Boolean,
        ): Boolean {
            val folded = text.folded()
            // « riz, » puis « sel » sont deux ingrédients ; « une branche de » puis « thym », un seul.
            val single = !isUnmeasured(text) || (open && !above.endsWith(","))
            val follows = continues(folded) && !text.first().isUpperCase()
            return (open || follows || origin.containsMatchIn(text)) &&
                single &&
                !number.containsMatchIn(text) &&
                ":" !in text &&
                !hidesQuantity(folded)
        }

        /** « pour le moule », en minuscule sous « 20 g de beurre », en est la suite. */
        private fun isSubtitle(
            text: String,
            first: Boolean = false,
        ) = (first || text.first().isUpperCase()) && subtitle.matches(text.folded())

        /** « râpées, persil » : ce qui suit la virgule est un autre ingrédient. */
        private fun continues(folded: String) =
            continuation.containsMatchIn(folded) &&
                folded
                    .replace(brackets, " ")
                    .split(clauses)
                    .drop(1)
                    .filter(String::isNotEmpty)
                    .all(continuation::containsMatchIn)

        /** Ligne qui attend une suite. */
        fun isOpen(text: String) =
            text.count { it == '(' } > text.count { it in ")]}" } || openEnd.containsMatchIn(text.replace(flour, ""))

        /** Quantité d'un autre ingrédient mêlée au nom. Parenthèses, tailles et « coupé en 8 » n'en sont pas. */
        private fun hidesQuantity(folded: String) =
            listOf(brackets, sizes, details, splits, spices)
                .fold(folded) { text, harmless -> text.replace(harmless, " ") }
                .let(otherQuantity::containsMatchIn)

        /** Ingrédient que la page donne sans quantité. Hors de ces mots, une quantité a pu se perdre à la lecture. */
        private fun isUnmeasured(entry: String): Boolean {
            val text = entry.folded()
            return openQuantity.matches(text) ||
                text.split(separators).filter(String::isNotEmpty).let { it.isNotEmpty() && it.all(seasoning::matches) }
        }

        fun ingredient(
            entry: String,
            servings: Int,
        ): RecipePhotoResult.Ingredient? =
            ingredientPattern.matchEntire(entry.folded())?.groupValues?.let { groups ->
                val (quantity, written, spoon) = groups.drop(1)
                val rest = groups.last()
                val name = entry.takeLast(rest.length).replace(namePrefix, "").trim()
                val folded = entry.folded()
                val readable = isFraction(quantity, folded) && !isAmbiguous(folded)
                val amount = if (readable) amount(quantity) else 0.0
                val code =
                    when {
                        spoon.isNotEmpty() -> "MLT"
                        written.isNotEmpty() -> units[written.removeSuffix("s")]
                        else -> "C62".takeIf { isCountable(rest, amount) }
                    }
                val value = perPortion(amount * spoonful(spoon), servings)
                if (code == null || value == null || !isName(name)) {
                    null
                } else {
                    RecipePhotoResult.Ingredient(name, value, code)
                }
            }

        /** « 30 cc » : centimètres cubes ; « 1,250 g » : milliers, pas décimales. « 1,500 kg » reste clair. */
        private fun isAmbiguous(entry: String) = ambiguous.containsMatchIn(entry)

        /** « 200/250 g » ou « 2/3 gousses » sont des plages : seules les fractions sans autre lecture sont admises. */
        private fun isFraction(
            quantity: String,
            entry: String,
        ) = when (quantity) {
            "1/2", "1/3", "1/4" -> !plural.containsMatchIn(entry)
            "2/3", "3/4" -> largeFraction.containsMatchIn(entry)
            else -> "/" !in quantity
        }

        private fun spoonful(spoon: String) =
            when {
                spoon.isEmpty() -> 1.0
                spoon.startsWith("s") -> TABLESPOON
                else -> TEASPOON
            }

        private fun isName(name: String): Boolean {
            val folded = name.folded()
            return name.length in 1..MAX_NAME &&
                name.first().isLetter() &&
                !range.containsMatchIn(folded) &&
                !hidesQuantity(folded)
        }

        /** Une centaine de pièces trahit une unité mal lue (« 2009 farine » pour « 200 g »). */
        private fun isCountable(
            name: String,
            amount: Double,
        ) = (amount <= MAX_SINGULAR || (amount <= MAX_COUNT && several.containsMatchIn(name))) &&
            "cuill" !in name && !lostUnit.containsMatchIn(name)

        /** Quantité écrite ; 0 quand elle est ambiguë, donc refusée. */
        private fun amount(quantity: String): Double {
            if (thousands.matches(quantity)) return 0.0
            val terms = quantity.split("/").map { it.replace(',', '.').toDoubleOrNull() ?: 0.0 }
            return fractions[quantity] ?: (terms.first() / (terms.getOrNull(1) ?: 1.0))
        }

        /** Quantité d'une portion, au millième ; `null` hors du contrat. */
        private fun perPortion(
            amount: Double,
            servings: Int,
        ): Double? =
            (amount / servings)
                .takeIf { it.isFinite() && it <= MAX_VALUE }
                ?.let { Math.round(it * PRECISION) / PRECISION }
                ?.takeIf { it > 0 }
    }
}
