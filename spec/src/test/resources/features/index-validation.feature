@validation
Feature: A bad diagram index fails the run

  Model and view ids are published addresses: they become IRI path segments, and a view id also
  names the rendered SVG. An index that would mint a broken or ambiguous identity is refused
  before anything is written, naming the offending entries — rather than producing a graph
  nobody can link to.

  Exit codes: 0 all good, 1 at least one file skipped, 2 the run never started.

  Background:
    Given a file "order-flow.puml" containing:
      """
      @startuml
      class OrderService
      @enduml
      """
    And a file "fulfilment-flow.puml" containing:
      """
      @startuml
      class ShippingService
      @enduml
      """

  Scenario Outline: An id that cannot be an IRI segment is refused
    Given a file "index.yaml" containing:
      """
      model:
        id: <model id>
      views:
        - id: <view id>
          file: order-flow.puml
      """
    When I convert "order-flow.puml" with the index "index.yaml"
    Then the run fails with exit code 2
    And the output mentions "Invalid id(s)"
    And the output mentions "<offending>"
    And nothing is written

    Examples: model ids
      | model id     | view id    | offending             |
      | "My Model"   | order-flow | model id 'My Model'   |
      | "order#v2"   | order-flow | model id 'order#v2'   |
      | "../escape"  | order-flow | model id '../escape'  |
      | "Order"      | order-flow | model id 'Order'      |

    Examples: view ids
      | model id     | view id      | offending              |
      | order-domain | "Order Flow" | view id 'Order Flow'   |
      | order-domain | "flow/one"   | view id 'flow/one'     |

  Scenario: Two views of one model cannot share a view id
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: flow
          file: order-flow.puml
        - id: flow
          file: fulfilment-flow.puml
      """
    When I convert "order-flow.puml fulfilment-flow.puml" with the index "index.yaml"
    Then the run fails with exit code 2
    And the output mentions "Duplicate view id(s)"
    And the output mentions "'flow' in model 'order-domain'"
    And nothing is written

  Scenario: A file cannot appear twice
    An alias is not a second identity. Two entries for one file would silently drop one of them,
    so it is refused; copy the rendered SVG instead.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: flow
          file: order-flow.puml
        - id: legacy-flow
          file: ./order-flow.puml
      """
    When I convert "order-flow.puml" with the index "index.yaml"
    Then the run fails with exit code 2
    And the output mentions "Duplicate file(s)"
    And nothing is written

  Scenario: A model with no views is refused
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
        title: "Order Domain"
      """
    When I convert "order-flow.puml" with the index "index.yaml"
    Then the run fails with exit code 2
    And the output mentions "declares 'model:' but no 'views:'"

  Scenario: The flat schema still refuses a repeated model id
    Given a file "index.yaml" containing:
      """
      diagrams:
        - id: order-flow
          file: order-flow.puml
        - id: order-flow
          file: fulfilment-flow.puml
      """
    When I convert "order-flow.puml fulfilment-flow.puml" with the index "index.yaml"
    Then the run fails with exit code 2
    And the output mentions "Duplicate model id(s)"

  @collision
  Scenario: Two views cannot claim one element with different identities
    Sharing an element namespace is the point of grouping — one component drawn twice is one
    resource. So the same id in two files *is* the same element, and a disagreement about what
    it is means the grouping is wrong.

    Given a file "clash-a.puml" containing:
      """
      @startuml
      class OrderService
      @enduml
      """
    And a file "clash-b.puml" containing:
      """
      @startuml
      interface OrderService
      @enduml
      """
    And a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: clash-a
          file: clash-a.puml
        - id: clash-b
          file: clash-b.puml
      """
    When I convert "clash-a.puml clash-b.puml" with the index "index.yaml"
    Then the run fails with exit code 2
    And the output mentions "Identity collision in model 'order-domain'"
    And the output mentions "claimed by two views"
    And nothing is written

  @collision
  Scenario: A call in one view and a reply in another are two messages
    A relationship has no id of its own in PlantUML, so one is synthesised — and the endpoints
    alone do not name an edge, because two participants exchange many messages. The label does,
    so it is what the id is built from, exactly as an element's id is built from its display
    name. Two views of one model can therefore each contribute their own message between the
    same pair.

    This used to collide. While the id was just {source}__{target} with a per-file repeat
    counter, and the namespace per model, a call in one view and a reply in another landed on one
    uml:Message carrying both labels and both messageSort values.

    Given a file "call.puml" containing:
      """
      @startuml
      participant ClientApp
      participant OrderService
      ClientApp -> OrderService: create order
      @enduml
      """
    And a file "reply.puml" containing:
      """
      @startuml
      participant ClientApp
      participant OrderService
      ClientApp --> OrderService: order created
      @enduml
      """
    And a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: call
          file: call.puml
        - id: reply
          file: reply.puml
      """
    When I convert "call.puml reply.puml" with the index "index.yaml"
    Then the run succeeds
    And the relationship noted "ClientApp__OrderService__create_order" has "uml:messageSort" "https://meta.linked.archi/uml/onto#SynchCall"
    And the relationship noted "ClientApp__OrderService__order_created" has "uml:messageSort" "https://meta.linked.archi/uml/onto#Reply"
    And the relationship noted "ClientApp__OrderService__create_order" has "skos:prefLabel" "create order"

  @collision
  Scenario: The same message drawn in two views is one message depicted twice
    The other half of the rule, and the reason identity is keyed on the label rather than on the
    view: one arrow drawn in two diagrams is one message, so it merges into a single resource
    with a link in each view. Scoping the id to the view would have split it.

    Given a file "arrow.puml" containing:
      """
      @startuml
      participant ClientApp
      participant OrderService
      ClientApp -> OrderService: create order
      @enduml
      """
    And a file "arrow-again.puml" containing:
      """
      @startuml
      participant ClientApp
      participant OrderService
      ClientApp -> OrderService: create order
      @enduml
      """
    And a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: arrow
          file: arrow.puml
        - id: arrow-again
          file: arrow-again.puml
      """
    When I convert "arrow.puml arrow-again.puml" with the index "index.yaml"
    Then the run succeeds
    And the relationship noted "ClientApp__OrderService__create_order" has "uml:messageSort" "https://meta.linked.archi/uml/onto#SynchCall"
    And the relationship noted "ClientApp__OrderService__create_order" is depicted in 2 views

  @collision
  Scenario: Two views spelling one message differently is reconciled, with a warning
    The label is case-normalised into the id, so "create order" and "Create Order" are the same
    message and mint one IRI — which is the point, an edited capital must not move a published
    address. An identifier that folds case cannot then turn round and demand case agreement, so
    this is not a collision and the run must not fail on it.

    It cannot be ignored either: both views emitted a prefLabel for that one IRI, and two of them
    in one language is not a legal SKOS resource. So one spelling is kept — the first seen — the
    other is dropped, and the warning names both files so the author can settle it at the source.

    Given a file "lower.puml" containing:
      """
      @startuml
      participant ClientApp
      participant OrderService
      ClientApp -> OrderService: create order
      @enduml
      """
    And a file "upper.puml" containing:
      """
      @startuml
      participant ClientApp
      participant OrderService
      ClientApp -> OrderService: Create Order
      @enduml
      """
    And a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: lower
          file: lower.puml
        - id: upper
          file: upper.puml
      """
    When I convert "lower.puml upper.puml" with the index "index.yaml"
    Then the run succeeds
    And the output mentions "was kept and the other dropped"
    And the output mentions "lower.puml"
    And the output mentions "upper.puml"
    # The substantive assertion: one label, not two. Succeeding while publishing both prefLabels
    # would have moved the defect from a conversion error into an invalid graph.
    And the relationship noted "ClientApp__OrderService__create_order" has labels:
      | create order |
    And the relationship noted "ClientApp__OrderService__create_order" is depicted in 2 views

  @collision @bpmn
  Scenario: A notation-native name is reconciled the same way
    BPMN carries the label as bpmn:name rather than skos:prefLabel, and its ids are tool-assigned,
    so "Task_1" in two unrelated processes really does merge. Reducing only the aligned predicate
    would leave the duplicate behind in the native one, so both are reduced.

    Given a file "ship-a.bpmn" containing:
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   id="Defs_a" targetNamespace="http://example.org/bpmn">
        <process id="Process_1" isExecutable="false">
          <task id="Task_1" name="Ship order"/>
        </process>
      </definitions>
      """
    And a file "ship-b.bpmn" containing:
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   id="Defs_b" targetNamespace="http://example.org/bpmn">
        <process id="Process_2" isExecutable="false">
          <task id="Task_1" name="ship order"/>
        </process>
      </definitions>
      """
    And a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: ship-a
          file: ship-a.bpmn
        - id: ship-b
          file: ship-b.bpmn
      """
    When I convert "ship-a.bpmn ship-b.bpmn" with the index "index.yaml"
    Then the run succeeds
    And the output mentions "was kept and the other dropped"
    And the resource "bpmn/order-domain/element/Task_1" has labels:
      | Ship order |
    And the resource "bpmn/order-domain/element/Task_1" has native names:
      | Ship order |

  @collision
  Scenario: Two views showing the same element agree, so they merge quietly
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: order-flow.puml
        - id: same-again
          file: same-again.puml
      """
    And a file "same-again.puml" containing:
      """
      @startuml
      class OrderService
      @enduml
      """
    When I convert "order-flow.puml same-again.puml" with the index "index.yaml"
    Then the run succeeds
    And there is exactly one element "plantuml/order-domain/element/OrderService"
    And the element "plantuml/order-domain/element/OrderService" is depicted in 2 views

  Scenario: An index that matches no input says so
    A run that silently converts nothing looks like success. The warning is the difference
    between "no work to do" and "your --diagrams-root is wrong".

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: absent
          file: not-here.puml
      """
    When I convert "order-flow.puml" with the index "index.yaml"
    Then the run succeeds
    And the output mentions "No input file matched the diagram index"

  Scenario: --model-id cannot name several models
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: order-flow.puml
      """
    When I convert "order-flow.puml fulfilment-flow.puml" with "--model-id one-for-both"
    Then the run fails with exit code 2
    And the output mentions "cannot be used with 2 input files"
    And nothing is written

  Scenario: --model-id is ignored when the index supplies ids
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: order-flow.puml
      """
    When I convert "order-flow.puml" with the index "index.yaml" and "--model-id ignored"
    Then the run succeeds
    And the output mentions "is ignored: the diagram index supplies the id"
    And the model "plantuml/order-domain/model" exists
