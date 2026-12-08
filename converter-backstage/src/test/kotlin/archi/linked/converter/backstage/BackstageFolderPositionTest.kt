package archi.linked.converter.backstage

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.LinkedHashModel
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals

/**
 * Folder membership positions are unique within a model, across the files that contribute to it.
 *
 * `schema:itemListElement` entries carry a `schema:position`, and the counters live on the emitter
 * rather than on the model, so they have to be told which model is being built.
 * `BaseLinkedArchiEmitter.resetState(modelId)` continues the counters while the model id is unchanged
 * and clears them when it changes; calling `resetState()` with no argument clears them on every call.
 *
 * This converter called it with no argument. An index-driven run — the mode its own `--help` recommends
 * for multi-repo setups — converts several catalog files into one model with one `emit` call each, so
 * every file restarted at position 1 and the model's Elements folder held several members claiming the
 * same position. Directory mode was unaffected, being a single call, so the two input modes disagreed.
 */
class BackstageFolderPositionTest {

    private val vf = SimpleValueFactory.getInstance()
    private val baseIri = "https://test.linked.archi/"
    private val schemaPosition = vf.createIRI("https://schema.org/position")
    private val schemaItem = vf.createIRI("https://schema.org/item")

    @TempDir
    lateinit var dir: File

    private fun catalog(name: String, componentName: String): File =
        File(dir, name).apply {
            writeText(
                """
                apiVersion: backstage.io/v1alpha1
                kind: Component
                metadata:
                  name: $componentName
                spec:
                  type: service
                """.trimIndent()
            )
        }

    /**
     * Converts [files] as separate inputs sharing [modelId], which is what the command's loop does
     * when a diagram index selects several files into one model.
     */
    private fun convertSharingOneModel(modelId: String, vararg files: File): Model {
        val parser = BackstageParser()
        val emitter = LinkedArchiEmitter()
        val merged = LinkedHashModel()
        for (file in files) {
            val model = parser.parse(file, modelId)
            merged.addAll(
                emitter.emit(
                    model,
                    ConversionOptions(inputFile = file, baseIri = baseIri, modelId = modelId),
                )
            )
        }
        return merged
    }

    /** Position to member, for the folder [folder]. */
    private fun Model.membership(folder: IRI): List<Pair<Int, String>> =
        filter(folder, vf.createIRI("https://schema.org/itemListElement"), null)
            .objects()
            .mapNotNull { it as? org.eclipse.rdf4j.model.Resource }
            .mapNotNull { node ->
                val position = filter(node, schemaPosition, null).objects()
                    .firstOrNull()?.stringValue()?.toIntOrNull()
                val item = filter(node, schemaItem, null).objects().firstOrNull()?.stringValue()
                if (position != null && item != null) position to item else null
            }
            .sortedBy { it.first }

    private fun elementsFolder(modelId: String) =
        vf.createIRI("${baseIri}backstage/$modelId/folder/Elements")

    @Test
    fun `two files in one model take consecutive positions`() {
        val rdf = convertSharingOneModel(
            "shared",
            catalog("a.yaml", "alpha-service"),
            catalog("b.yaml", "beta-service"),
        )

        val membership = rdf.membership(elementsFolder("shared"))
        assertEquals(2, membership.size, "both elements should be listed, was $membership")
        assertEquals(
            listOf(1, 2),
            membership.map { it.first },
            "positions must be unique within a folder, was $membership",
        )
    }

    @Test
    fun `positions restart when the model changes`() {
        // The counters are per model, so a second model in the same run starts again at 1 rather
        // than continuing from the first one's total.
        val parser = BackstageParser()
        val emitter = LinkedArchiEmitter()
        val merged = LinkedHashModel()
        for ((modelId, file) in listOf(
            "first" to catalog("a.yaml", "alpha-service"),
            "second" to catalog("b.yaml", "beta-service"),
        )) {
            merged.addAll(
                emitter.emit(
                    parser.parse(file, modelId),
                    ConversionOptions(inputFile = file, baseIri = baseIri, modelId = modelId),
                )
            )
        }

        assertEquals(listOf(1), merged.membership(elementsFolder("first")).map { it.first })
        assertEquals(listOf(1), merged.membership(elementsFolder("second")).map { it.first })
    }
}
