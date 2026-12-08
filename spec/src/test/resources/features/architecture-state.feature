@lifecycle
Feature: A diagram says which architecture it describes — baseline, target, or transitional

  A repository holds the same architecture several times over: how it is today, how it is meant to
  end up, and the stable plateaus in between. Without a way to say which, the graph merges them — a
  target-state component and its baseline counterpart become one resource making contradictory
  claims, and a query for "what runs today" returns things nobody has built yet.

  `architectureState:` answers that, with the three individuals the core ontology defines:
  `arch:Baseline`, `arch:Target`, `arch:Transitional`.

  **This is not the publication status.** The two are easy to confuse and answer different
  questions:

  | Field | Question | Subject |
  |---|---|---|
  | `status:` | has this diagram been released? | the diagram as a document |
  | `architectureState:` | which reality does it describe? | the architecture |

  A target-state diagram can be perfectly `publish`ed — finished, reviewed, and describing a future
  that does not exist yet. Neither field implies anything about the other.

  The value is a **closed set**, so an unrecognised one fails the run. The same statement can be
  written through the generic annotation route, and there a typo emits a link to a term nothing
  defines and nothing complains, because a generic predicate has no set of values to check against.
  That is the whole reason this is a field of its own.

  Background:
    Given a file "current.puml" containing:
      """
      @startuml
      class OrderService
      @enduml
      """

  # ── In the source file ────────────────────────────────────────────────────

  Scenario: The author declares it beside the diagram
    When I convert "current.puml" with "--emit-extension-data"
    Then the run succeeds

    Given a file "planned.puml" containing:
      """
      '!la-architecture-state target
      @startuml
      class OrderService
      @enduml
      """
    When I convert "planned.puml"
    Then the run succeeds
    And "plantuml/planned/view/planned" links to "arch:Target" via "arch:architectureState"

  Scenario: It is not gated behind --emit-extension-data
    Which reality a diagram describes is a property of the diagram, like its status — not data
    borrowed from a modelling tool's extension point, which is what that flag is about.

    Given a file "planned.puml" containing:
      """
      '!la-architecture-state target
      @startuml
      class OrderService
      @enduml
      """
    When I convert "planned.puml"
    Then the run succeeds
    And "plantuml/planned/view/planned" links to "arch:Target" via "arch:architectureState"

  Scenario Outline: A spelling the ontology itself records is accepted
    Every alias is a `skos:altLabel` on the individual in `core-onto.ttl`, so the words an author
    reaches for are the words the vocabulary already claims.

    Given a file "planned.puml" containing:
      """
      '!la-architecture-state <token>
      @startuml
      class OrderService
      @enduml
      """
    When I convert "planned.puml"
    Then the run succeeds
    And "plantuml/planned/view/planned" links to "<concept>" via "arch:architectureState"

    Examples:
      | token       | concept          |
      | baseline    | arch:Baseline    |
      | as-is       | arch:Baseline    |
      | As Is       | arch:Baseline    |
      | target      | arch:Target      |
      | to-be       | arch:Target      |
      | TARGET      | arch:Target      |
      | transitional| arch:Transitional |
      | intermediate| arch:Transitional |

  Scenario: A typo fails the run rather than publishing a term nothing defines
    Given a file "broken.puml" containing:
      """
      '!la-architecture-state Targt
      @startuml
      class OrderService
      @enduml
      """
    When I convert "broken.puml"
    Then the run fails with exit code 2
    And the output mentions "Unknown architectureState 'Targt'"
    And the output mentions "baseline, target, transitional"
    And nothing is written

  Scenario: A publication status here is refused, and told where it belongs
    The confusion the two vocabularies are most exposed to.

    Given a file "broken.puml" containing:
      """
      '!la-architecture-state draft
      @startuml
      class OrderService
      @enduml
      """
    When I convert "broken.puml"
    Then the run fails with exit code 2
    And the output mentions "not the publication status"
    And nothing is written

  # ── In the diagram index ──────────────────────────────────────────────────

  Scenario: The index states it per view and per model
    Each level describes itself. Unlike `status:`, a model-level value is not a default for its
    views: the ontology puts `arch:architectureState` on a Model as readily as on a view, so a
    model saying `baseline` is a claim about the model.

    Given a file "planned.puml" containing:
      """
      @startuml
      class PaymentService
      @enduml
      """
    And a file "index.yaml" containing:
      """
      model:
        id: order-domain
        architectureState: baseline
      views:
        - id: as-built
          file: current.puml
        - id: planned
          file: planned.puml
          architectureState: target
      """
    When I convert "current.puml planned.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/model" links to "arch:Baseline" via "arch:architectureState"
    And "plantuml/order-domain/view/planned" links to "arch:Target" via "arch:architectureState"
    And "plantuml/order-domain/view/as-built" has no "arch:architectureState"

  Scenario: An unknown value in the index fails the run, naming the file
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: as-built
          file: current.puml
          architectureState: nonsense
      """
    When I convert "current.puml" with the index "index.yaml"
    Then the run fails with exit code 2
    And the output mentions "Unknown architectureState 'nonsense'"
    And nothing is written

  # ── The two routes together ───────────────────────────────────────────────

  Scenario: Both routes agreeing is fine
    Given a file "planned.puml" containing:
      """
      '!la-architecture-state target
      @startuml
      class PaymentService
      @enduml
      """
    And a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: planned
          file: planned.puml
          architectureState: target
      """
    When I convert "planned.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/planned" links to "arch:Target" via "arch:architectureState"

  Scenario: Both routes disagreeing is refused rather than resolved by precedence
    Baseline and target are opposite claims about one diagram. Preferring either silently would
    publish a future architecture as current, or the reverse — so unlike a prefix declared twice,
    neither route wins.

    Given a file "planned.puml" containing:
      """
      '!la-architecture-state target
      @startuml
      class PaymentService
      @enduml
      """
    And a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: planned
          file: planned.puml
          architectureState: baseline
      """
    When I convert "planned.puml" with the index "index.yaml"
    Then the run fails with exit code 2
    And the output mentions "Conflicting architectureState"
    And nothing is written

  # ── Independent of the publication status ─────────────────────────────────

  Scenario: A target diagram can be published, because the two fields say different things
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: planned
          file: current.puml
          status: publish
          architectureState: target
      """
    When I convert "current.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/planned" links to "arch:Target" via "arch:architectureState"
    And "plantuml/order-domain/view/planned" has "adms:status" "http://purl.org/adms/status/Completed"

  Scenario: Saying nothing asserts nothing
    A repository that has never distinguished baseline from target is not thereby claiming
    everything is baseline, so there is no default.

    When I convert "current.puml"
    Then the run succeeds
    And nothing in the graph has "arch:architectureState"
