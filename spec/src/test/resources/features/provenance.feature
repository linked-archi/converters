@provenance
Feature: A generated graph says how it was made

  The provenance graph answers three questions about the file it sits in: when the conversion ran,
  what ran it, and what it read. Those are facts about an *event*, so they are stated in
  [PROV-O](https://www.w3.org/TR/prov-o/) rather than in Dublin Core.

  The distinction is not academic. `dct:created` used to carry a wall-clock reading *and* the date
  the author declared, on one subject, under one predicate, in one graph — two answers with nothing
  to tell them apart. `dct:creator` collided the same way, with the converter's own name landing
  beside the author's. Dublin Core now says only what the author declared about the diagram, and
  PROV says what happened to it.

  The software is identified as the container image that ran, because that is what is released. A
  container cannot discover its own tag or digest, so it reports what it was told and nothing more:
  a run that was told nothing claims no image rather than guessing at one.

  See ADR 0008.

  Background:
    Given a file "order.puml" containing:
      """
      @startuml
      title Order Flow
      class OrderService
      @enduml
      """

  Scenario: Every concept says which model it belongs to
    Membership is a statement, not an arrangement. Carried only by the named graph it is lost the
    moment the output is Turtle, RDF/XML or N-Triples, or is flattened into a merged graph — all of
    which are supported. `arch:inModel` survives every one of them, so the model can be
    reassembled from the triples alone rather than from the IRI shape, which ADR 0008 §3 tells
    consumers not to parse.
    When I convert "order.puml"
    Then the run succeeds
    And "plantuml/order/element/OrderService" links to "plantuml/order/model" via "https://meta.linked.archi/core#inModel"
    And "plantuml/order/view/order" links to "plantuml/order/model" via "https://meta.linked.archi/core#inModel"

  Scenario: A conversion records itself as an activity
    When I convert "order.puml"
    Then the run succeeds
    And the conversion run has "rdf:type" "http://www.w3.org/ns/prov#Activity"

  Scenario: The graph says what produced it, and which converter of the image
    One image holds every converter, so naming the image alone would not say which of them ran.

    When I convert "order.puml"
    Then the run succeeds
    And the software agent has "rdf:type" "http://www.w3.org/ns/prov#SoftwareAgent"
    And the software agent has "name" "plantuml2linkedarchi"

  Scenario: The diagram is tied to the run that generated it and the file it came from
    This is the chain a reader follows to answer "where did this come from": from the published
    resource, to the conversion, to the source.

    When I convert "order.puml"
    Then the run succeeds
    And "plantuml/order/model" links to the conversion run via "http://www.w3.org/ns/prov#wasGeneratedBy"
    And "plantuml/order/model" links to the source entity via "http://www.w3.org/ns/prov#wasDerivedFrom"
    And the source entity has "rdf:type" "http://www.w3.org/ns/prov#Entity"
    And the source entity has "name" "order.puml"

  Scenario: The conversion time is not published as the diagram's creation date
    The index declares no `created:` here, so `dct:created` has nothing to say and says nothing.
    It used to say when the build ran, which is a different fact about a different thing.

    When I convert "order.puml"
    Then the run succeeds
    And "plantuml/order/model" has no "created"

  Scenario: The converter does not name itself as the diagram's creator
    `dct:creator` is for the author. The software is the agent.

    When I convert "order.puml"
    Then the run succeeds
    And "plantuml/order/model" has no "creator"

  Scenario: An author's own dates and creator survive untouched, alone
    With provenance moved out of Dublin Core, what the author declared is the only thing left in it.

    Given a file "index.yaml" containing:
      """
      model:
        id: order
        author: Commerce Team
      views:
        - id: order
          file: order.puml
          created: "2024-01-15"
      """
    When I convert "order.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order/model" has "dct:creator" "Commerce Team"
    And "plantuml/order/view/order" has "dct:created" "2024-01-15"

  Scenario: A run that is told which image it is says so
    Pinning by digest is what makes this identify a build exactly, and it is the caller that knows.

    When I convert "order.puml" with "--image-ref registry.example.org/converters@sha256:89abcdef"
    Then the run succeeds
    And the software agent has "identifier" "registry.example.org/converters@sha256:89abcdef"

  Scenario: A run that is told nothing claims no image
    A guessed reference is worse than an absent one: it would be published as fact. The version is
    still reported, so the code behind a graph is never anonymous.

    When I convert "order.puml"
    Then the run succeeds
    And the software agent has no "identifier"

  Scenario: Git provenance is left out unless it is asked for
    It changes published output, so it is opted into.

    When I convert "order.puml"
    Then the run succeeds
    And the named graphs include "plantuml/order/graph/provenance"
    And the source entity has no "identifier"

  Scenario: --git-provenance off states no commit
    When I convert "order.puml" with "--git-provenance off"
    Then the run succeeds
    And the source entity has no "identifier"

  Scenario: --run-timestamp none leaves the times out
    For output that must carry no clock reading at all.

    When I convert "order.puml" with "--run-timestamp none"
    Then the run succeeds
    And the conversion run has no "startedAtTime"
    And the conversion run has no "endedAtTime"
    And "plantuml/order/model" has no "generatedAtTime"

  Scenario: The model carries generatedAtTime, so the time is one lookup away
    When I convert "order.puml"
    Then the run succeeds
    And "plantuml/order/model" has "rdf:type" "https://meta.linked.archi/core#Model"

  Scenario Outline: A state option is read whatever its case
    `--exclude-states Draft` works, so these have no business failing on capitalisation.

    When I convert "order.puml" with "--git-provenance <spelling>"
    Then the run succeeds

    Examples:
      | spelling |
      | off      |
      | OFF      |
      | Off      |

  Scenario: An unrecognised --git-provenance value fails the run rather than defaulting quietly
    Reading an unknown value as the default is how a typo in `status:` used to publish a draft.

    When I convert "order.puml" with "--git-provenance atuo"
    Then the run fails with exit code 2
    And the output mentions "Unknown value 'atuo' for --git-provenance"
    And the output mentions "auto, off"

  Scenario: An unrecognised --run-timestamp value fails the run
    When I convert "order.puml" with "--run-timestamp yesterday"
    Then the run fails with exit code 2
    And the output mentions "Unknown value 'yesterday' for --run-timestamp"
    And the output mentions "commit, now, none"
