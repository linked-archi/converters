package archi.linked.converter.archimate

import archi.linked.converter.archimate.exchange.ExchangeParser
import archi.linked.converter.archimate.rdf.ConverterConfig
import archi.linked.converter.archimate.rdf.LinkedArchiEmitter
import archi.linked.converter.core.Conformance
import archi.linked.converter.core.TypeMapping
import archi.linked.converter.core.validation.AssetStore
import archi.linked.converter.core.validation.PublishedAssets
import org.eclipse.rdf4j.model.Model
import org.eclipse.rdf4j.model.impl.SimpleValueFactory
import org.eclipse.rdf4j.model.vocabulary.RDF
import org.eclipse.rdf4j.rio.RDFFormat
import org.eclipse.rdf4j.rio.Rio
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An ArchiMate view says which viewpoint it conforms to, and the model says it is ArchiMate — ADR 0006.
 *
 * The `viewpoint` attribute is in every Exchange file Archi exports, and this converter parsed it
 * **nowhere**: `grep -rn viewpoint converter-archimate/src` returned nothing before this change. So the
 * one statement an ArchiMate view makes about its own kind was read off disk and thrown away.
 */
class ArchiMateViewpointTest {

    private val vf = SimpleValueFactory.getInstance()
    private val arch = "https://meta.linked.archi/core#"
    private val am = "https://meta.linked.archi/archimate3/onto#"
    private val vis = "https://meta.linked.archi/core-vis#"
    private val amvp = Conformance.ViewpointNamespaces.ARCHIMATE
    private val base = "https://example.org/g/"

    /**
     * A model whose views carry [viewpoints] as their `viewpoint` attribute, in order.
     *
     * One element per view so nothing is empty; the elements are irrelevant to what is asserted.
     */
    private fun exchange(vararg viewpoints: String?): String {
        val views = viewpoints.withIndex().joinToString("\n") { (i, vp) ->
            val attr = vp?.let { """ viewpoint="$it"""" } ?: ""
            "<view identifier=\"id-view-$i\" xsi:type=\"Diagram\"$attr>" +
                "<name xml:lang=\"en\">View $i</name>" +
                "<node identifier=\"id-node-$i\" elementRef=\"id-elem-1\" x=\"0\" y=\"0\" w=\"10\" h=\"10\"/>" +
                "</view>"
        }
        // Assembled by concatenation rather than as one interpolated raw string: `trimIndent()` runs
        // *after* interpolation, so a multi-line insert at column 0 makes the common indent 0 and the
        // XML declaration keeps its leading spaces — which is not a well-formed document.
        return """<?xml version="1.0" encoding="UTF-8"?>
<model xmlns="http://www.opengroup.org/xsd/archimate/3.0/"
       xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
       identifier="id-model-vp-test">
  <name xml:lang="en">Viewpoint Test</name>
  <elements>
    <element identifier="id-elem-1" xsi:type="ApplicationComponent">
      <name xml:lang="en">Web Portal</name>
    </element>
  </elements>
  <views>
""" + views + """
  </views>
</model>
"""
    }

    private fun convert(xml: String): Model {
        val parsed = ByteArrayInputStream(xml.toByteArray()).use { ExchangeParser.parse(it, includeViews = true) }
        val config = ConverterConfig(
            base = base,
            modelId = "vp-test",
            nsCore = arch,
            nsArchimate = am,
            nsCoreVis = vis,
            includeViews = true,
            emitDirectRelationshipTriples = false,
            strictTypeMapping = false,
            skipUnmapped = false,
            validateRefs = false,
            typeMapping = TypeMapping.EMPTY,
            runTimestamp = OffsetDateTime.now(),
        )
        val baos = ByteArrayOutputStream()
        LinkedArchiEmitter.write(parsed, config, baos, RDFFormat.TRIG)
        return Rio.parse(ByteArrayInputStream(baos.toByteArray()), base, RDFFormat.TRIG)
    }

    private fun viewpoints(graph: Model): List<String> =
        graph.filter(null, vf.createIRI(arch, "viewConformsToViewpoint"), null)
            .map { it.`object`.stringValue() }
            .sorted()

    /** The attribute is read at all — the regression this class is named for. */
    @Test
    fun `the viewpoint attribute is parsed`() {
        val parsed = ByteArrayInputStream(exchange("Application Cooperation").toByteArray())
            .use { ExchangeParser.parse(it, includeViews = true) }
        assertEquals("Application Cooperation", parsed.views.single().viewpoint)
    }

    /**
     * The twenty-five ArchiMate 3.2 viewpoints, as the specification names them and Archi writes them in
     * the `viewpoint` attribute.
     */
    private val specificationNames = listOf(
        "Organization", "Application Structure", "Information Structure", "Technology", "Layered",
        "Physical", "Product", "Application Usage", "Technology Usage", "Business Process Cooperation",
        "Application Cooperation", "Service Realization", "Implementation and Deployment", "Stakeholder",
        "Goal Realization", "Requirements Realization", "Motivation", "Strategy", "Capability Map",
        "Value Stream", "Outcome Realization", "Resource Map", "Project", "Migration",
        "Implementation and Migration",
    )

    /**
     * The names resolve to the published individuals, `…Viewpoint` each.
     *
     * `Business Process Co-operation` also checks the normalisation, since the hyphen has to fall out
     * for it to match `BusinessProcessCooperationViewpoint`; `Organization Viewpoint` that a trailing
     * "viewpoint" word is dropped.
     */
    @Test
    fun `viewpoint names resolve to published individuals`() {
        val graph = convert(
            exchange(
                "Application Cooperation",
                "Information Structure",
                "Layered",
                "Business Process Co-operation",
                "Organization Viewpoint",
                "Application Structure",
                "Value Stream",
            )
        )
        assertEquals(
            listOf(
                "${amvp}ApplicationCooperationViewpoint",
                "${amvp}ApplicationStructureViewpoint",
                "${amvp}BusinessProcessCooperationViewpoint",
                "${amvp}InformationStructureViewpoint",
                "${amvp}LayeredViewpoint",
                "${amvp}OrganizationViewpoint",
                "${amvp}ValueStreamViewpoint",
            ),
            viewpoints(graph),
        )
    }

    /** Every ArchiMate 3.2 viewpoint is recognised, each as a viewpoint of its own. */
    @Test
    fun `every specification viewpoint resolves`() {
        val claimed = viewpoints(convert(exchange(*specificationNames.toTypedArray())))
        assertEquals(specificationNames.size, claimed.size, "every name should resolve")
        assertEquals(specificationNames.size, claimed.toSet().size, "no two names should share an individual")
    }

    /**
     * What the converter claims is what the published catalogue defines.
     *
     * Read from `archimate3/viewpoints` as the validator fetches it: when meta renamed the viewpoints
     * (`amvp:InformationStructureVP`, `amvp:Organization` became `…Viewpoint`), a table checked only
     * against itself went on writing the old names, which nothing defined. Skipped when the catalogue
     * cannot be fetched.
     */
    @Test
    fun `every viewpoint claimed is defined by the published catalogue`(@TempDir assets: File) {
        val catalogue = runCatching {
            AssetStore(assets, "viewpoint-test", persist = false).resolve(PublishedAssets.ARCHIMATE_VIEWPOINTS).let { input ->
                input.open().use { Rio.parse(it, PublishedAssets.ARCHIMATE_VIEWPOINTS.url, input.format) }
            }
        }.getOrNull()
        assumeTrue(catalogue != null, "the published ArchiMate 3.2 viewpoint catalogue could not be fetched")
        val defined = catalogue!!.filter(null, RDF.TYPE, vf.createIRI(arch, "Viewpoint"))
            .subjects()
            .map { it.stringValue() }
            .filter { it.startsWith(amvp) }
            .toSet()
        val claimed = viewpoints(convert(exchange(*specificationNames.toTypedArray()))).toSet()
        assertEquals(emptySet(), claimed - defined, "claimed but not defined by the catalogue")
        assertEquals(emptySet(), defined - claimed, "defined by the catalogue but not recognised")
    }

    /**
     * An ArchiMate 2.x name is neither dropped nor translated to a 3.2 successor: the view conforms to a
     * viewpoint of the model's own, which has that name and says nothing else.
     *
     * Measured on two real Exchange files: Archimetal resolved 18 of 83 views and Archisurance 9 of 16,
     * and every other view named one of these. Some have a plausible 3.2 successor and `Introductory`
     * has none at all, so a mapping would be the converter's editorial judgement presented as the
     * author's statement — and dropping the name, as this converter did, left most of a 2.1 model's
     * views saying nothing of their kind. The viewpoint the file names is kept as the file names it.
     */
    @Test
    fun `an ArchiMate 2 viewpoint name is a viewpoint of the model's own, not a guessed successor`() {
        val graph = convert(exchange("Introductory", "Business Function", "Infrastructure", "introductory viewpoint"))
        val own = "${base}model/vp-test/viewpoint/"
        assertEquals(
            listOf(
                "${own}BusinessFunctionViewpoint",
                "${own}InfrastructureViewpoint",
                "${own}IntroductoryViewpoint",
                "${own}IntroductoryViewpoint",
            ),
            viewpoints(graph),
        )
        // Each is stated once, however many views name it: a viewpoint, with the name the format lists.
        for ((local, name) in listOf(
            "IntroductoryViewpoint" to "Introductory",
            "BusinessFunctionViewpoint" to "Business Function",
            "InfrastructureViewpoint" to "Infrastructure",
        )) {
            val said = graph.filter(vf.createIRI(own + local), null, null)
            assertEquals(
                setOf(
                    RDF.TYPE.stringValue() to "${arch}Viewpoint",
                    "http://www.w3.org/2004/02/skos/core#prefLabel" to name,
                ),
                said.map { it.predicate.stringValue() to it.`object`.stringValue() }.toSet(),
                local,
            )
            val label = said.first { it.predicate.stringValue().endsWith("prefLabel") }.`object` as org.eclipse.rdf4j.model.Literal
            assertEquals("en", label.language.orElse(null), local)
        }
        // Nothing of ArchiMate 3.2's catalogue is claimed for them: Infrastructure is not read as Technology.
        assertTrue(viewpoints(graph).none { it.startsWith(amvp) })
    }

    /** Every name the format lists that ArchiMate 3.2 has no viewpoint of: the 3.x list's three, and 2.1's eight. */
    @Test
    fun `every name the format lists and ArchiMate 3 2 lacks is a viewpoint of the model's own`() {
        val listed = listOf(
            "Application Platform" to "ApplicationPlatformViewpoint",
            "Goal Contribution" to "GoalContributionViewpoint",
            "Principles" to "PrinciplesViewpoint",
            "Introductory" to "IntroductoryViewpoint",
            "Actor Co-operation" to "ActorCooperationViewpoint",
            "Business Function" to "BusinessFunctionViewpoint",
            "Business Process" to "BusinessProcessViewpoint",
            "Application Behavior" to "ApplicationBehaviorViewpoint",
            "Infrastructure" to "InfrastructureViewpoint",
            "Infrastructure Usage" to "InfrastructureUsageViewpoint",
            "Landscape Map" to "LandscapeMapViewpoint",
        )
        val graph = convert(exchange(*listed.map { it.first }.toTypedArray()))
        assertEquals(
            listed.map { "${base}model/vp-test/viewpoint/${it.second}" }.sorted(),
            viewpoints(graph),
        )
        val names = graph.filter(null, RDF.TYPE, vf.createIRI(arch, "Viewpoint")).subjects().associate { viewpoint ->
            viewpoint.stringValue().substringAfterLast('/') to
                graph.filter(viewpoint, vf.createIRI("http://www.w3.org/2004/02/skos/core#prefLabel"), null).objects().single().stringValue()
        }
        assertEquals(listed.associate { it.second to it.first }, names)
    }

    /**
     * A name neither ArchiMate 3.2 nor the exchange format lists is dropped rather than guessed at: a
     * viewpoint minted for any value at all would be one nothing defines.
     */
    @Test
    fun `a viewpoint name nothing lists is dropped rather than guessed`() {
        val graph = convert(exchange("Payments Flow", "Viewpoint", "Technology Realization"))
        assertTrue(viewpoints(graph).isEmpty(), "a name nothing lists has no viewpoint to claim")
        assertTrue(graph.filter(null, RDF.TYPE, vf.createIRI(arch, "Viewpoint")).isEmpty())
    }

    /** A view with no `viewpoint` attribute claims nothing, and is not an error. */
    @Test
    fun `a view without a viewpoint claims none`() {
        assertTrue(viewpoints(convert(exchange(null))).isEmpty())
    }

    /**
     * Every view is `arch:Diagram` whether or not it declares a viewpoint.
     *
     * Needed for the conformance shape rather than for tidiness: `umlvp`/`amvp` viewpoints declare
     * `arch:viewType arch:Diagram`, and `ViewTypeConformanceShape` checks a view's `rdf:type` against
     * that. Only `arch:View` was emitted before.
     */
    @Test
    fun `every view is typed as a diagram`() {
        val graph = convert(exchange("Layered", null))
        val diagrams = graph.filter(null, org.eclipse.rdf4j.model.vocabulary.RDF.TYPE, vf.createIRI(arch, "Diagram"))
        assertEquals(2, diagrams.size, "both views should be arch:Diagram, viewpoint or not")
    }

    /** The model records that it is expressed in ArchiMate 3.2. */
    @Test
    fun `the model conforms to the ArchiMate metamodel`() {
        val graph = convert(exchange("Layered"))
        assertEquals(
            listOf(Conformance.Metamodels.ARCHIMATE_3_2),
            graph.filter(null, vf.createIRI(arch, "modelConformsToMetamodel"), null)
                .map { it.`object`.stringValue() },
        )
    }
}
