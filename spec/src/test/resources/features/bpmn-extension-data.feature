@extensions
Feature: Extension data reaches the graph

  A BPMN file can carry data the BPMN metamodel knows nothing about — which capability a process
  realizes, which application serves a task, which ArchiMate element it is the same thing as — as
  foreign-namespace children of `bpmn:extensionElements`. Those links used to convert without
  error and without effect: the payload was dropped and only an empty `bpmn:ExtensionElements`
  node came out, which made BPMN the only authored notation whose external references were
  unqueryable.

  **The extension element's own qualified name is the predicate.** XML resolves prefixes in element
  names natively — it is the one place it does — so `<am:realizes>` arrives already carrying its
  namespace, and there is no carrier vocabulary to adopt and no namespace option to pass. What
  still needs resolving is the *object*, because that lives in an attribute value where XML will not
  help.

  The names below are terms from published ontologies: `arch:` for Linked.Archi core, `am:` for
  ArchiMate 3, plus `owl:` and `skos:`. Nothing in the converter requires that — a consumer can
  point at their own ontology and these rules apply unchanged — but the specifications model the
  standard vocabulary, because a specification is also documentation. The `x:` namespace appears
  only for facts no published ontology has a term for.

  Background:
    Given a file "geo.bpmn" containing:
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:dce="http://purl.org/dc/elements/1.1/"
                   xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"
                   xmlns:arch="https://meta.linked.archi/core#"
                   xmlns:am="https://meta.linked.archi/archimate3/onto#"
                   xmlns:skos="http://www.w3.org/2004/02/skos/core#"
                   xmlns:owl="http://www.w3.org/2002/07/owl#"
                   xmlns:kg="https://example.org/graph/"
                   xmlns:archi="https://example.org/archimate/"
                   xmlns:lx="https://leanix.example.com/factsheet/"
                   xmlns:x="https://example.org/vocab#"
                   id="Definitions_1" targetNamespace="https://example.org/bpmn/">
        <process id="Process_Geo" name="Geo Mapping" isExecutable="false">

          <extensionElements>
            <dce:title>Geo Mapping</dce:title>
            <dce:creator>Reference Data Team</dce:creator>
            <am:realizes rdf:resource="kg:CAP-MasterDataManagement"/>
          </extensionElements>

          <serviceTask id="Task_Map" name="Map source geo to target geo">
            <extensionElements>
              <am:serves rdf:resource="lx:APP-refdata-importer" direction="Backward"/>
              <owl:sameAs rdf:resource="archi:id-abc123-GeoMapping"/>
              <arch:refines>archi:BusinessProcess-GeoMapping</arch:refines>
            </extensionElements>
          </serviceTask>

          <serviceTask id="Task_Enrich" name="Enrich reference data">
            <extensionElements>
              <arch:masterDataSource rdf:resource="lx:APP-refdata-importer"/>
              <x:costCentre>CC-4711</x:costCentre>
              <x:serviceLevel>
                <x:tier>gold</x:tier>
                <x:responseTime>PT4H</x:responseTime>
              </x:serviceLevel>
              <x:criticality level="high">tier-1</x:criticality>
              <x:unused/>
            </extensionElements>
          </serviceTask>

          <userTask id="Task_Review" name="Review unmatched rows">
            <extensionElements>
              <skos:related rdf:resource="kg:CAP-DataQuality" direction="Both"/>
              <skos:closeMatch rdf:resource="kg:CAP-Sideways" direction="Sideways"/>
            </extensionElements>
          </userTask>

          <manualTask id="Task_Manual" name="Reconcile by hand">
            <extensionElements>
              <skos:exactMatch rdf:resource="nowhere:CAP-Unknown"/>
              <arch:partOf rdf:resource="CAP-BareName"/>
            </extensionElements>
          </manualTask>

          <task id="Task_Legacy" name="Authored against the superseded wrapper">
            <extensionElements>
              <x:link type="am:realizes" target="kg:CAP-Legacy"/>
            </extensionElements>
          </task>

          <sequenceFlow id="Flow_1" sourceRef="Task_Map" targetRef="Task_Enrich"/>
        </process>
      </definitions>
      """

  # ── The gate ──────────────────────────────────────────────────────────────

  Scenario: Nothing is mapped unless asked for
    A file authored in a modelling tool is full of that tool's own extension elements, so
    mapping them unasked would add triples to every existing model on upgrade.

    When I convert "geo.bpmn"
    Then the run succeeds
    And no IRI in the graph contains "example.org/graph/"
    And no IRI in the graph contains "leanix.example.com"
    And no IRI in the graph contains "example.org/vocab#"

  Scenario: A namespace option without the gate says it will do nothing
    A run that silently does less than the author expects is worth a word.

    When I convert "geo.bpmn" with "--ns-global-id https://example.org/graph/"
    Then the run succeeds
    And the output mentions "--ns-global-id is ignored without --emit-extension-data"

  # ── The element name is the predicate ─────────────────────────────────────

  Scenario: An ArchiMate term written as the element name becomes the predicate
    `am:realizes` needs no option and no `type` attribute: the XML parser resolved it.

    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And "bpmn/geo/element/Process_Geo" links to "kg:CAP-MasterDataManagement" via "am:realizes"

  Scenario: A core term works the same way
    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And "bpmn/geo/element/Task_Enrich" links to "lx:APP-refdata-importer" via "arch:masterDataSource"

  Scenario: Identity needs no special case, because owl:sameAs is just a predicate
    Most cross-model references are typed relations that identity cannot express, so identity is
    one predicate among them rather than a mechanism of its own.

    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And "bpmn/geo/element/Task_Map" links to "archi:id-abc123-GeoMapping" via "owl:sameAs"

  Scenario: Text that names a resource is a link, not a literal
    An author who writes a declared CURIE as the content plainly means a reference, and letting
    it become a string is the defect this whole mapping exists to remove.

    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And "bpmn/geo/element/Task_Map" links to "archi:BusinessProcess-GeoMapping" via "arch:refines"

  Scenario: A control attribute is not mistaken for data
    `direction` and `rdf:resource` say how to map the element; they are not facts about it.

    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And nothing in the graph has "skos:direction"
    And nothing in the graph has "rdf:resource"

  # ── Direction ─────────────────────────────────────────────────────────────

  Scenario: direction Both writes the inverse triple as well
    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And "bpmn/geo/element/Task_Review" links to "kg:CAP-DataQuality" via "skos:related"
    And "kg:CAP-DataQuality" links to "bpmn/geo/element/Task_Review" via "skos:related"

  Scenario: direction Backward writes only the inverse triple
    `am:serves` runs from the application, so a task naming the application that serves it needs
    the inverse triple rather than a newly invented inverse term.

    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And "lx:APP-refdata-importer" links to "bpmn/geo/element/Task_Map" via "am:serves"
    But "bpmn/geo/element/Task_Map" does not link to "lx:APP-refdata-importer" via "am:serves"

  Scenario: An unrecognised direction is reported and read as Forward
    The relation itself is well formed, so dropping the link would lose data over a formality.

    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And the output mentions "declares direction 'Sideways'"
    And the output mentions "Read as Forward"
    And "bpmn/geo/element/Task_Review" links to "kg:CAP-Sideways" via "skos:closeMatch"

  # ── Values that cannot be resolved ────────────────────────────────────────

  Scenario: An undeclared prefix is reported rather than silently emitted as a link
    Emitting `nowhere:CAP-Unknown` as an IRI would produce a link that resolves nowhere. The value
    survives as a literal so nothing authored is lost, and the warning names the fix.

    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And the output mentions "prefix 'nowhere:' in 'nowhere:CAP-Unknown' is not declared"
    And the output mentions "xmlns:nowhere"
    And "bpmn/geo/element/Task_Manual" has the literal "nowhere:CAP-Unknown" for "skos:exactMatch"
    And "bpmn/geo/element/Task_Manual" has no IRI-valued "skos:exactMatch"

  Scenario: A bare rdf:resource resolves against the global id base
    When I convert "geo.bpmn" with "--emit-extension-data --ns-global-id https://example.org/graph/"
    Then the run succeeds
    And "bpmn/geo/element/Task_Manual" links to "kg:CAP-BareName" via "arch:partOf"

  Scenario: Without a global id base a bare name has nothing to resolve against
    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And the output mentions "--ns-global-id"
    And "bpmn/geo/element/Task_Manual" has no IRI-valued "arch:partOf"

  # ── Data with no published term ───────────────────────────────────────────

  Scenario: A leaf becomes one literal-valued predicate in its own namespace
    A cost centre has no term in any published architecture ontology. The predicate namespace comes
    from the document's own `xmlns:x`, so this needs no option either.

    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And "bpmn/geo/element/Task_Enrich" has the literal "CC-4711" for "vocab:costCentre"

  Scenario: A group keeps its parts together on a node of its own
    Two service levels on one element have to stay distinguishable, which flattening them onto
    the element would prevent.

    The node has an IRI under the element's, named after what it holds, so a second conversion and a
    merge of two versions recognise it.

    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And "bpmn/geo/element/Task_Enrich" has a "vocab:serviceLevel" node with:
      | vocab:tier         | gold |
      | vocab:responseTime | PT4H |
    And no node in the graph is a blank node

  Scenario: An unprefixed attribute is read against its own element's namespace
    XML gives an unprefixed attribute no namespace at all, and `level` on its own is not a
    predicate, so the element it qualifies is the only sensible place to read it from.

    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And "bpmn/geo/element/Task_Enrich" has a "vocab:criticality" node with:
      | vocab:level | high |

  Scenario: An empty element with nothing to record is left out
    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And "bpmn/geo/element/Task_Enrich" has no "vocab:unused"

  # ── The superseded wrapper ────────────────────────────────────────────────

  Scenario: The superseded type and target wrapper is reported, not mapped as junk
    An earlier design wrapped the predicate in a carrier element and put it in a `type` attribute,
    where XML does not resolve prefixes. Mapping such a file now would take the carrier's own name
    as the predicate and emit literals called `type` and `target` — junk that looks like data. It
    is refused, and the message shows the direct form to write instead.

    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And the output mentions "the predicate is the element name"
    And the output mentions "<am:realizes rdf:resource="
    And no IRI in the graph contains "vocab#link"

  # ── What is left alone ────────────────────────────────────────────────────

  Scenario: The file's own dc metadata is not mapped a second time as extension data
    Those fields are already read into the provenance graph. Mapping them here as well would
    state one fact under two vocabularies.

    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And "bpmn/geo/model" has the literal "Geo Mapping" for "dct:title"
    And nothing in the graph has "vocab:title"
    And nothing in the graph has "vocab:creator"

  Scenario: The extensionElements container is not a resource of its own
    It is a container the serialization needs, but the metamodel declares no class for it.
    Its contents are mapped onto the element it hangs off.

    When I convert "geo.bpmn" with "--emit-extension-data"
    Then the run succeeds
    And no IRI in the graph contains "/extensionElements"
    And no IRI in the graph contains "bpmn/onto#ExtensionElements"
    And "bpmn/geo/element/Task_Map" links to "archi:id-abc123-GeoMapping" via "owl:sameAs"

  # ── Statements about the diagram, not about an element ─────────────────────

  Scenario: The index states something about the view and about the model
    `bpmn:extensionElements` nests inside the element it annotates, so a `.bpmn` has nowhere to put
    a statement about the diagram as a whole. The index does: `links:` and `data:` written directly
    on a view entry are about that view, and on the `model:` entry about the model.

    Given a file "index.yaml" containing:
      """
      prefixes:
        arch: https://meta.linked.archi/core#
        x: https://example.org/vocab#
      model:
        id: geo-domain
        links:
          arch:architectureState: arch:Baseline
      views:
        - id: geo-mapping
          file: geo.bpmn
          links:
            arch:architectureState: arch:Target
          data:
            x:reviewedBy: Jane Doe
      """
    When I convert "geo.bpmn" with the index "index.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "bpmn/geo-domain/view/geo-mapping" links to "arch:Target" via "arch:architectureState"
    And "bpmn/geo-domain/view/geo-mapping" has the literal "Jane Doe" for "vocab:reviewedBy"
    And "bpmn/geo-domain/model" links to "arch:Baseline" via "arch:architectureState"

  Scenario: A view-level statement does not land on the elements in the view
    Given a file "index.yaml" containing:
      """
      prefixes:
        arch: https://meta.linked.archi/core#
      model:
        id: geo-domain
      views:
        - id: geo-mapping
          file: geo.bpmn
          links:
            arch:architectureState: arch:Target
      """
    When I convert "geo.bpmn" with the index "index.yaml" and "--emit-extension-data"
    Then the run succeeds
    And "bpmn/geo-domain/element/Task_Map" has no "arch:architectureState"
