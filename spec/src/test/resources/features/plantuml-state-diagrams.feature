@plantuml
Feature: A state diagram converts to a state machine
  A state diagram used to convert to classes joined by associations. Three things were wrong at once
  and only one of them was visible.

  A simple state came out `uml:Class`, because a state is a leaf and the leaf mapping had no branch
  for one — only *composite* states were right, being groups. A transition came out
  `uml:Association`, because PlantUML reports `-->` in a state diagram with no decoration and a
  normal line, indistinguishable from a class-diagram association, so the only thing that could tell
  them apart was the diagram kind. And `[*]` was dropped entirely, having no label, then reappeared as
  a relationship endpoint with no type on it.

  The first two were invisible to validation: `uml:Class` is a `Classifier`, so it satisfied the very
  association shapes the transitions were being checked against. Only the third was reported.

  Background:
    Given a file "machine.puml" containing:
      """
      '!la-model: order-domain
      '!la-view: order-state
      @startuml
      title Order state
      [*] --> Idle
      Idle --> Running: start
      state Running {
        [*] --> Warming
        Warming --> Hot: heat
        Hot --> [*]
      }
      Running --> [*]: done
      @enduml
      """

  Scenario: A simple state is a State, not a Class
    When I convert "machine.puml"
    Then the run succeeds
    And "plantuml/order-domain/element/Idle" is in the graph
    And "plantuml/order-domain/element/Idle" has "rdf:type" "https://meta.linked.archi/uml/onto#State"
    And "plantuml/order-domain/element/Idle" is not an "https://meta.linked.archi/uml/onto#Class"
    And "plantuml/order-domain/element/Warming" has "rdf:type" "https://meta.linked.archi/uml/onto#State"

  Scenario: A composite state is a State too
    When I convert "machine.puml"
    Then the run succeeds
    And "plantuml/order-domain/element/Running" has "rdf:type" "https://meta.linked.archi/uml/onto#State"

  Scenario: A transition is a Transition, not an Association
    `uml:Transition` is declared a subclass of `arch:QualifiedRelationship` upstream, so retyping
    keeps the core alignment — and takes these nodes out of the scope of the association shapes,
    which is how the reported violations disappear rather than being argued down.

    When I convert "machine.puml"
    Then the run succeeds
    And the relationship noted "Idle__Running__start" has "rdf:type" "https://meta.linked.archi/uml/onto#Transition"
    And the relationship noted "Idle__Running__start" has "rdf:type" "https://meta.linked.archi/core#QualifiedRelationship"
    And the relationship noted "Idle__Running__start" is not an "https://meta.linked.archi/uml/onto#Association"
    And the relationship noted "start__Idle__transition" has "rdf:type" "https://meta.linked.archi/uml/onto#Transition"

  Scenario: The initial `[*]` is a Pseudostate and says which kind
    Without its kind, an initial pseudostate cannot be told from a join or a choice. PlantUML can only
    express the initial one, so that is the only value ever written.

    When I convert "machine.puml"
    Then the run succeeds
    And "plantuml/order-domain/element/start" has "rdf:type" "https://meta.linked.archi/uml/onto#Pseudostate"
    And "plantuml/order-domain/element/start" has "uml:pseudostateKind" "https://meta.linked.archi/uml/onto#InitialPseudostate"

  Scenario: The final `[*]` is a FinalState, which is a different thing
    UML draws the distinction and PlantUML reports it, so it is not inferred from the direction of the
    transition: the initial vertex is transient and the machine passes through it, the final one is a
    State the machine rests in.

    When I convert "machine.puml"
    Then the run succeeds
    And "plantuml/order-domain/element/end" has "rdf:type" "https://meta.linked.archi/uml/onto#FinalState"
    And "plantuml/order-domain/element/end" is not an "https://meta.linked.archi/uml/onto#Pseudostate"

  Scenario: Both ends of `[*]` are typed elements rather than bare endpoints
    The defect that produced the original violations. These were dropped as elements — `[*]` has no
    label — and then minted as relationship endpoints with no `rdf:type`, satisfying neither
    `uml:Classifier` nor `arch:ModelConcept`.

    When I convert "machine.puml"
    Then the run succeeds
    And "plantuml/order-domain/element/start" has "rdf:type" "https://meta.linked.archi/core#ModelConcept"
    And "plantuml/order-domain/element/end" has "rdf:type" "https://meta.linked.archi/core#ModelConcept"
    And "plantuml/order-domain/element/start" has "skos:prefLabel" "initial"
    And "plantuml/order-domain/element/end" has "skos:prefLabel" "final"

  Scenario: A nested region has its own vertices
    PlantUML scopes the name to the region, so the machine's outer start does not merge with the
    region's.

    When I convert "machine.puml"
    Then the run succeeds
    And "plantuml/order-domain/element/start_Running" has "rdf:type" "https://meta.linked.archi/uml/onto#Pseudostate"
    And "plantuml/order-domain/element/end_Running" has "rdf:type" "https://meta.linked.archi/uml/onto#FinalState"

  Scenario: A class diagram is unaffected
    The diagram kind is what selects all of the above, so nothing here may leak into the notation it
    was already handling correctly.

    Given a file "classes.puml" containing:
      """
      '!la-model: shop
      '!la-view: shop
      @startuml
      title Shop
      class Alpha
      class Beta
      Alpha --> Beta: owns
      @enduml
      """
    When I convert "classes.puml"
    Then the run succeeds
    And "plantuml/shop/element/Alpha" has "rdf:type" "https://meta.linked.archi/uml/onto#Class"
    And the relationship noted "Alpha__Beta__owns" has "rdf:type" "https://meta.linked.archi/uml/onto#Association"
