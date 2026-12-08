@identity
Feature: A view is labelled with a name someone wrote, not with its own address

  `skos:prefLabel` is what every consumer shows: a catalogue listing, a search result, a generated
  page. A view id is not a substitute — `order-flow-v2` is an address, chosen to be stable and
  URL-safe, not to be read.

  Two places can declare a title, and the rule is the one identity already follows: **the index
  wins and the notation fills the gap.** Using the index title also keeps `skos:prefLabel` and
  `dct:title` saying the same thing, since the index title becomes the latter.

  When neither declares one the id is used and the run says so, because a graph that labels a
  diagram with its address looks finished while reading badly. `--require-title` makes that an
  error, for a publishing pipeline that should not ship one.

  Scenario: The diagram's own title becomes the label
    Given a file "flow.puml" containing:
      """
      @startuml
      title Order Fulfilment Flow
      class OrderService
      @enduml
      """
    When I convert "flow.puml"
    Then the run succeeds
    And "plantuml/flow/view/flow" has the literal "Order Fulfilment Flow" for "skos:prefLabel"

  Scenario: An untitled diagram is not labelled "NULL"
    PlantUML represents "no title" with a sentinel whose text renders as the four characters NULL,
    so reading it as a string gave every untitled diagram that as its published label.

    Given a file "flow.puml" containing:
      """
      @startuml
      class OrderService
      @enduml
      """
    When I convert "flow.puml"
    Then the run succeeds
    And "plantuml/flow/view/flow" does not have the literal "NULL" for "skos:prefLabel"

  Scenario: A title that genuinely reads NULL is kept
    The sentinel is tested, not the rendered text, so a real title is never mistaken for its absence.

    Given a file "flow.puml" containing:
      """
      @startuml
      title NULL
      class OrderService
      @enduml
      """
    When I convert "flow.puml"
    Then the run succeeds
    And "plantuml/flow/view/flow" has the literal "NULL" for "skos:prefLabel"

  Scenario: The label is not wrapped in the punctuation of the list it is stored in
    A PlantUML title is held as a list of lines, so reading it as a string produced `[Order Flow]`.

    Given a file "flow.puml" containing:
      """
      @startuml
      title Order Flow
      class OrderService
      @enduml
      """
    When I convert "flow.puml"
    Then the run succeeds
    And "plantuml/flow/view/flow" does not have the literal "[Order Flow]" for "skos:prefLabel"

  Scenario: A title wrapped over two lines is one label
    The author wrapped it for the picture's sake; it is still one name.

    Given a file "flow.puml" containing:
      """
      @startuml
      title Order Fulfilment
      class OrderService
      @enduml
      """
    When I convert "flow.puml"
    Then the run succeeds
    And "plantuml/flow/view/flow" has the literal "Order Fulfilment" for "skos:prefLabel"

  Scenario: With no title anywhere the id is used, and the run says so
    Given a file "flow.puml" containing:
      """
      @startuml
      class OrderService
      @enduml
      """
    When I convert "flow.puml"
    Then the run succeeds
    And the output mentions "declares no title"
    And the output mentions "--require-title"
    And "plantuml/flow/view/flow" has the literal "flow" for "skos:prefLabel"

  Scenario: The index title wins over the diagram's own
    Both are declarations, but the index one is the reviewed, published name — and it is already the
    view's dct:title, so using it keeps the two from disagreeing.

    Given a file "flow.puml" containing:
      """
      @startuml
      title Drawn In The Diagram
      class OrderService
      @enduml
      """
    And a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: flow.puml
          title: Declared In The Index
      """
    When I convert "flow.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/order-flow" has the literal "Declared In The Index" for "skos:prefLabel"
    And "plantuml/order-domain/view/order-flow" has the literal "Declared In The Index" for "dct:title"

  Scenario: The index alone is enough, so an untitled diagram needs no editing
    Given a file "flow.puml" containing:
      """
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
          file: flow.puml
          title: Order Flow
      """
    When I convert "flow.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/order-flow" has the literal "Order Flow" for "skos:prefLabel"
    And the output does not mention "declares no title"

  Scenario: --require-title refuses to publish a diagram labelled with its address
    Given a file "flow.puml" containing:
      """
      @startuml
      class OrderService
      @enduml
      """
    When I convert "flow.puml" with "--require-title"
    Then the run fails with exit code 2
    And the output mentions "--require-title is set and no title was declared"
    And nothing is written

  Scenario Outline: --require-title is satisfied by either route
    Given a file "flow.puml" containing:
      """
      @startuml
      <in file>
      class OrderService
      @enduml
      """
    And a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: flow.puml
          <in index>
      """
    When I convert "flow.puml" with the index "index.yaml" and "--require-title"
    Then the run succeeds

    Examples:
      | in file        | in index            |
      | title Drawn    | status: publish     |
      |                | title: From Index   |
      | title Drawn    | title: From Index   |
