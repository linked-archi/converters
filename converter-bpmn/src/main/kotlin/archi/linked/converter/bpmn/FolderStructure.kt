package archi.linked.converter.bpmn

import archi.linked.converter.core.IriMinting
import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.ValueFactory
import org.eclipse.rdf4j.model.impl.SimpleValueFactory

/**
 * Derives the folder hierarchy for a single BPMN model:
 *
 *   <modelId>/
 *     Elements/
 *     Relationships/
 *     Views/
 *
 * These are the three folders every converter emits, so one query reaches the folders of every
 * notation. Element type is carried by `rdf:type`, which is what a consumer selects on
 * (`?e a bpmn:UserTask`); folders carry containment only.
 *
 * The model is the top-level folder and the other three are scoped under it, so folders never
 * accumulate `dct:isPartOf` and `schema:itemListElement` entries from several models.
 */
class FolderStructure(
    private val baseIri: String,
    private val opts: ConversionOptions
) {
    private val vf: ValueFactory = SimpleValueFactory.getInstance()
    private val mint = IriMinting(vf, baseIri, "bpmn", opts.modelId)

    data class FolderNode(
        val iri: IRI,
        val name: String,
        val parentIri: IRI?,
        val children: MutableList<FolderNode> = mutableListOf()
    )

    val allFolders = mutableListOf<FolderNode>()
    private val folderByIri = mutableMapOf<IRI, FolderNode>()

    /** Tracks next schema:position per folder for itemListElement emission. */
    val memberPositions = mutableMapOf<IRI, Int>()

    val elementsFolder: IRI
    val relationshipsFolder: IRI
    val viewsFolder: IRI

    init {
        val modelId = opts.modelId

        // Model is the top-level folder
        val modelFolder = addFolder(FolderNode(folderIri(listOf("bpmn", modelId)), modelId, null))

        elementsFolder = folderIri(listOf("bpmn", modelId, "Elements"))
        addFolder(FolderNode(elementsFolder, "Elements", modelFolder.iri))

        relationshipsFolder = folderIri(listOf("bpmn", modelId, "Relationships"))
        addFolder(FolderNode(relationshipsFolder, "Relationships", modelFolder.iri))

        viewsFolder = folderIri(listOf("bpmn", modelId, "Views"))
        addFolder(FolderNode(viewsFolder, "Views", modelFolder.iri))

        // Initialize member positions after child folders are counted
        for (f in allFolders) memberPositions[f.iri] = f.children.size + 1
    }

    private fun addFolder(node: FolderNode): FolderNode {
        allFolders.add(node)
        folderByIri[node.iri] = node
        node.parentIri?.let { folderByIri[it]?.children?.add(node) }
        return node
    }

    /** Returns the next schema:position for a member added to [folderIri] and increments. */
    fun nextPosition(folderIri: IRI): Int = memberPositions.merge(folderIri, 1) { a, _ -> a + 1 }!! - 1

    /**
     * `{base}bpmn/{modelId}/folder/{…}`, minted by the shared [IriMinting] so a BPMN folder has
     * the same IRI shape as every other converter's.
     */
    private fun folderIri(segments: List<String>): IRI =
        mint.folderIri(*segments.toTypedArray())
}
