package fr.parcourses.feature.lists

import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.model.ListRole
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

// Pastille « Ranger « X » » et choix du rayon sur l'écran Liste (#186).
@RunWith(AndroidJUnit4::class)
class ChosenCategoryViewModelTest : ListsTest() {
    private fun ListDetailUiState.rows() = sections.flatMap { it.items }

    private fun openModel(): ListDetailViewModel {
        val id = runBlocking { lists.createList("Courses", clock).id }
        return detailModel(id).also { model -> model.uiState.await { it.isLoaded } }
    }

    private fun ListDetailViewModel.enter(text: String) {
        type(text)
        submit()
    }

    private fun ListDetailViewModel.awaitOffer() = checkNotNull(uiState.await { it.aisleOffer != null }.aisleOffer)

    @Test
    fun anUnknownItemIsOfferedThenFiledAndRemembered() {
        val model = openModel()
        model.enter("lait")
        assertNull(model.uiState.await { it.rows().size == 1 }.aisleOffer)
        model.enter("goupillon")
        assertEquals("goupillon", model.awaitOffer().label)

        model.openAislePicker()
        model.uiState.await { it.choosingAisle != null }
        model.chooseAisle("baby")
        val filed = model.uiState.await { state -> state.sections.any { it.categoryId == "baby" } }
        assertNull(filed.aisleOffer)
        assertNull(filed.choosingAisle)
        // Annoncé une fois écrit, et une seule fois.
        assertEquals(
            "baby",
            model.uiState
                .await { it.filedAisle != null }
                .filedAisle
                ?.categoryId,
        )
        model.aisleAnnounced()
        model.uiState.await { it.filedAisle == null }

        // Le mot est connu : plus de pastille.
        model.enter("goupillon")
        val again = model.uiState.await { it.rows().size == 3 }
        assertNull(again.aisleOffer)
        assertEquals(
            2,
            again.sections
                .single { it.categoryId == "baby" }
                .items.size,
        )
    }

    @Test
    fun theOfferLeavesOnTheNextGesture() {
        val model = openModel()
        model.enter("terreau")
        model.awaitOffer()
        model.type("l")
        model.uiState.await { it.aisleOffer == null }

        model.enter("terreau")
        model.awaitOffer()
        model.toggle(
            model.uiState.value
                .rows()
                .first(),
        )
        model.uiState.await { it.aisleOffer == null }

        model.enter("terreau")
        model.awaitOffer()
        model.delete(
            model.uiState.value
                .rows()
                .last(),
        )
        model.uiState.await { it.aisleOffer == null }
    }

    /** Pastille du dernier ajout seulement : ni celle d'un ajout dépassé, ni après avoir quitté l'écran. */
    @Test
    fun aLateWriteDoesNotBringTheOfferBack() {
        val model = openModel()
        model.enter("goupillon")
        model.enter("lait")
        assertNull(model.uiState.await { it.rows().size == 2 }.aisleOffer)
        model.enter("terreau")
        model.dismissAisleOffer()
        assertNull(model.uiState.await { it.rows().size == 3 }.aisleOffer)
    }

    /** « Autres » choisi exprès est un choix : on ne le redemande pas. */
    @Test
    fun otherCanBeChosenOnPurpose() {
        val model = openModel()
        model.enter("goupillon")
        model.awaitOffer()
        model.openAislePicker()
        model.uiState.await { it.choosingAisle != null }
        model.chooseAisle("other")
        model.uiState.await { state -> state.rows().any { it.chosenCategoryId == "other" } }
        model.enter("goupillon")
        assertNull(model.uiState.await { it.rows().size == 2 }.aisleOffer)
    }

    /** Article supprimé ailleurs, ou liste passée en lecture seule : la feuille des rayons se ferme. */
    @Test
    fun thePickerClosesWhenTheItemCanNoLongerChange() {
        val model = openModel()
        model.enter("goupillon")
        val row =
            model.uiState
                .await { it.rows().size == 1 }
                .rows()
                .single()
        model.openAislePicker(row)
        model.uiState.await { it.choosingAisle != null }
        runBlocking { lists.deleteItem(row.id, clock) }
        model.uiState.await { it.rows().isEmpty() && it.choosingAisle == null }

        model.enter("goupillon")
        val second =
            model.uiState
                .await { it.rows().size == 1 }
                .rows()
                .single()
        runBlocking { db.lists().setRole(model.listId.value, ListRole.Viewer) }
        model.uiState.await { !it.sharing.capabilities.canEditItems }
        model.openAislePicker(second)
        assertNull(model.uiState.value.choosingAisle)
    }

    /** La relecture d'une dictée montre déjà les rayons : le choix fait là suit l'article, sans pastille. */
    @Test
    fun aDictatedChoiceReachesTheItem() =
        runBlocking {
            val model = openModel()
            val entries = analyzer.analyzeSpoken("goupillon", emptyList()).map { it.copy(chosenCategoryId = "baby") }
            val written = model.submit(entries)
            val state = model.uiState.await { it.rows().size == 1 }
            assertEquals(1, written.await())
            assertEquals("baby", state.rows().single().categoryId)
            assertNull(state.aisleOffer)
        }
}
