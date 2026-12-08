@identity
Feature: An identity is declared, and a published one does not change silently

  A model ID is the IRI namespace of everything in the model; a view ID names a diagram and its
  rendered SVG. Both are published addresses. Three rules follow: an identity may be declared in
  the source file or the index, the two must agree, and changing one that has already been
  published requires saying so.

  See ADR 0001 (ownership of model identity) and ADR 0003 (changing a published identity).

  Background:
    Given a file "flow.puml" containing:
      """
      @startuml
      class OrderService
      @enduml
      """

  @require-id
  Scenario: Without --require-id the filename supplies the identity
    When I convert "flow.puml"
    Then the run succeeds
    And the model "plantuml/flow/model" exists

  @require-id
  Scenario: With --require-id an undeclared identity fails the run
    When I convert "flow.puml" with "--require-id"
    Then the run fails with exit code 2
    And the output mentions "no model id was declared for 'flow.puml'"
    And nothing is written

  @require-id
  Scenario: A declared id is held to the same shape wherever it is declared
    An index validates its own entries. --model-id and an in-file declaration are declarations
    too, so they are validated identically rather than reaching the IRI unchecked.

    When I convert "flow.puml" with "--model-id My-Model"
    Then the run fails with exit code 2
    And the output mentions "Invalid model id 'My-Model'"
    And nothing is written

  @require-id
  Scenario: A filename that cannot be an id is reported, not silently used
    The filename is a derivation rather than a declaration, so it warns instead of failing —
    --require-id is what turns it into an error.

    Given a file "Order-Flow.puml" containing:
      """
      @startuml
      class OrderService
      @enduml
      """
    When I convert "Order-Flow.puml"
    Then the run succeeds
    And the output mentions "is not a valid id"
    And the output mentions "pass --require-id to make this an error"

  @in-file
  Scenario: A PlantUML source can declare its own model and view
    Given a file "declared.puml" containing:
      """
      '!la-model: order-domain
      '!la-view: order-flow
      @startuml
      class OrderService
      @enduml
      """
    When I convert "declared.puml" with "--require-id"
    Then the run succeeds
    And the model "plantuml/order-domain/model" exists
    And the views are:
      | plantuml/order-domain/view/order-flow |

  @in-file
  Scenario: A declaration inside the diagram body is not an identity
    Only the header is read, so an identity cannot be hidden among the shapes.

    Given a file "late.puml" containing:
      """
      @startuml
      '!la-model: sneaky
      class OrderService
      @enduml
      """
    When I convert "late.puml" with "--require-id"
    Then the run fails with exit code 2
    And the output mentions "no model id was declared"

  @in-file
  Scenario: Source and index must agree
    Given a file "declared.puml" containing:
      """
      '!la-view: order-flow
      @startuml
      class OrderService
      @enduml
      """
    And a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: renamed-flow
          file: declared.puml
          status: publish
      """
    When I convert "declared.puml" with the index "index.yaml"
    Then the run fails with exit code 2
    And the output mentions "Conflicting view id for 'declared.puml'"
    And the output mentions "the source file declares 'order-flow'"
    And nothing is written

  @in-file
  Scenario: Agreement between source and index is accepted
    Given a file "declared.puml" containing:
      """
      '!la-view: order-flow
      @startuml
      class OrderService
      @enduml
      """
    And a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: declared.puml
          status: publish
      """
    When I convert "declared.puml" with the index "index.yaml"
    Then the run succeeds
    And the views are:
      | plantuml/order-domain/view/order-flow |

  @identity-change
  Scenario: The first indexed run records the identities it published
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: flow.puml
          status: publish
      """
    When I convert "flow.puml" with the index "index.yaml"
    Then the run succeeds
    And "identity-lock.yaml" records the view "order-flow" for "flow.puml"

  @identity-change
  Scenario: Renaming a published view id fails
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: flow.puml
          status: publish
      """
    And I convert "flow.puml" with the index "index.yaml"
    When the index "index.yaml" is replaced with:
      """
      model:
        id: order-domain
      views:
        - id: fulfilment
          file: flow.puml
          status: publish
      """
    And I convert "flow.puml" with the index "index.yaml"
    Then the run fails with exit code 2
    And the output mentions "view id was published as 'order-flow', now 'fulfilment'"
    And "identity-lock.yaml" records the view "order-flow" for "flow.puml"

  @identity-change
  Scenario: Declaring the previous id under formerIds authorises the change and emits an alias
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: flow.puml
          status: publish
      """
    And I convert "flow.puml" with the index "index.yaml"
    When the index "index.yaml" is replaced with:
      """
      model:
        id: order-domain
      views:
        - id: fulfilment
          formerIds: [order-flow]
          file: flow.puml
          status: publish
      """
    And I convert "flow.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/fulfilment" has "replaces" "https://example.org/la/plantuml/order-domain/view/order-flow"
    And "plantuml/order-domain/view/order-flow" has "isReplacedBy" "https://example.org/la/plantuml/order-domain/view/fulfilment"
    And "identity-lock.yaml" records the view "fulfilment" for "flow.puml"

  @identity-change
  Scenario: An alias stays in the graph for as long as it is declared
    The lock records the new id as soon as the rename is published, so a later run sees no change.
    The alias comes from the declaration instead, and is emitted every time the model is converted
    — otherwise a re-publish would drop it and the previous IRI would stop resolving.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: fulfilment
          formerIds: [order-flow]
          file: flow.puml
          status: publish
      """
    And I convert "flow.puml" with the index "index.yaml"
    When I convert "flow.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/order-flow" has "isReplacedBy" "https://example.org/la/plantuml/order-domain/view/fulfilment"

  @identity-change
  Scenario: A superseded model id is declared on the model and aliases the model IRI
    formerIds are read at the level they sit on: on the model they supersede the model id, on a
    view the view id. A model rename relocates the whole namespace, so it is the model IRI that
    gets the alias.

    Given a file "index.yaml" containing:
      """
      model:
        id: orders
      views:
        - id: order-flow
          file: flow.puml
          status: publish
      """
    And I convert "flow.puml" with the index "index.yaml"
    When the index "index.yaml" is replaced with:
      """
      model:
        id: order-domain
        formerIds: [orders]
      views:
        - id: order-flow
          file: flow.puml
          status: publish
      """
    And I convert "flow.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/model" has "replaces" "https://example.org/la/plantuml/orders/model"
    And "plantuml/orders/model" has "isReplacedBy" "https://example.org/la/plantuml/order-domain/model"

  @identity-change
  Scenario: render also writes the SVG under the superseded view id
    A view id names the rendered file as well as the IRI, so a rename relocates a published image
    URL too. The declaration keeps both resolving: the alias triple for the IRI, a copy of the
    picture for the URL.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: fulfilment
          formerIds: [order-flow]
          file: flow.puml
          status: publish
      """
    When I render "flow.puml" with the index "index.yaml"
    Then the run succeeds
    And the output mentions "Also wrote superseded name: order-flow.svg"
    And the rendered files are:
      | fulfilment.svg |
      | order-flow.svg |

  @identity-change
  Scenario: A model-level formerIds does not rename the SVG
    An SVG is named after the view, so a superseded model id leaves the filename alone. It is
    aliased in the graph, not on disk.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
        formerIds: [orders]
      views:
        - id: fulfilment
          file: flow.puml
          status: publish
      """
    When I render "flow.puml" with the index "index.yaml"
    Then the run succeeds
    And the rendered files are:
      | fulfilment.svg |

  @identity-change
  Scenario: --allow-identity-change accepts an undeclared rename
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: flow.puml
          status: publish
      """
    And I convert "flow.puml" with the index "index.yaml"
    When the index "index.yaml" is replaced with:
      """
      model:
        id: order-domain
      views:
        - id: fulfilment
          file: flow.puml
          status: publish
      """
    And I convert "flow.puml" with the index "index.yaml" and "--allow-identity-change"
    Then the run succeeds
    And "identity-lock.yaml" records the view "fulfilment" for "flow.puml"
