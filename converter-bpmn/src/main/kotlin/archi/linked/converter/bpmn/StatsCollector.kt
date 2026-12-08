package archi.linked.converter.bpmn

import org.eclipse.rdf4j.model.IRI
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF

object StatsCollector {

    private val vf = SimpleValueFactory.getInstance()

    fun collect(model: Model, fileName: String, modelId: String, opts: ConversionOptions): ConversionStats {
        val archElement = vf.createIRI(opts.typeMapping.vocabIri("arch:Element", opts.nsCore + "Element"))
        val archQualRel = vf.createIRI(opts.typeMapping.vocabIri("arch:QualifiedRelationship", opts.nsCore + "QualifiedRelationship"))
        val archDiagram = vf.createIRI(opts.typeMapping.vocabIri("arch:Diagram", opts.nsCore + "Diagram"))
        val archvisNode = vf.createIRI(opts.typeMapping.vocabIri("archvis:ArchNode", opts.nsCoreVis + "ArchNode"))
        val archvisLink = vf.createIRI(opts.typeMapping.vocabIri("archvis:Link", opts.nsCoreVis + "Link"))

        fun countType(type: IRI) = model.filter(null, RDF.TYPE, type).subjects().size

        val elements = countType(archElement)
        val relationships = countType(archQualRel)
        val diagrams = countType(archDiagram)
        val shapes = countType(archvisNode)
        val edges = countType(archvisLink)

        // Labels: typed as archvis:ArchNode but also bpmndi:BPMNLabel
        val bpmnLabel = vf.createIRI(MetaModel.BPMNDI_BASE, "BPMNLabel")
        val labels = countType(bpmnLabel)

        // Folders
        val archFolder = vf.createIRI(opts.nsCore + "Folder")
        val folders = countType(archFolder)

        val fileStats = ConversionStats.FileStats(
            fileName = fileName,
            modelId = modelId,
            elements = elements,
            relationships = relationships,
            diagrams = diagrams,
            shapes = shapes - labels, // shapes includes labels (both archvis:ArchNode), subtract
            edges = edges,
            labels = labels,
            triples = model.size
        )

        return ConversionStats(
            filesConverted = 1,
            elements = elements,
            relationships = relationships,
            diagrams = diagrams,
            shapes = shapes - labels,
            edges = edges,
            labels = labels,
            folders = folders,
            totalTriples = model.size,
            perFile = listOf(fileStats)
        )
    }
}
