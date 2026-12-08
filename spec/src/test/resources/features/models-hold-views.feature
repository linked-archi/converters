@grouping
Feature: A diagram is a view of a model

  In the core ontology a diagram is an arch:View inside an arch:Model. The diagram index says
  so: it names the model once and lists the diagrams it holds. Every view of a model converts
  into that model's namespace, so an element drawn in two diagrams is one element.

  Background:
    Given a file "order-flow.puml" containing:
      """
      @startuml
      title Order Flow
      class OrderService
      class PaymentService
      OrderService --> PaymentService : authorises
      @enduml
      """
    And a file "fulfilment-flow.puml" containing:
      """
      @startuml
      title Fulfilment Flow
      class OrderService
      class ShippingService
      OrderService --> ShippingService : requests
      @enduml
      """

  Scenario: Two diagrams become two views of one model
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
        title: "Order Domain"
        author: "Commerce Team"
      views:
        - id: order-flow
          file: order-flow.puml
          status: publish
          title: "Order Flow"
        - id: fulfilment-flow
          file: fulfilment-flow.puml
          status: publish
      """
    When I convert "order-flow.puml fulfilment-flow.puml" with the index "index.yaml"
    Then the run succeeds
    And the model "plantuml/order-domain/model" exists
    And the views are:
      | plantuml/order-domain/view/order-flow      |
      | plantuml/order-domain/view/fulfilment-flow |
    And each view is part of the model "plantuml/order-domain/model"

  Scenario: An element drawn in both diagrams is one element
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: order-flow.puml
        - id: fulfilment-flow
          file: fulfilment-flow.puml
      """
    When I convert "order-flow.puml fulfilment-flow.puml" with the index "index.yaml"
    Then the run succeeds
    And there is exactly one element "plantuml/order-domain/element/OrderService"
    And the element "plantuml/order-domain/element/OrderService" is depicted in 2 views
    And the folder "plantuml/order-domain/folder/Elements" lists "plantuml/order-domain/element/OrderService" once
    And no node in the graph is a blank node

  Scenario: View membership is stated semantically as well as visually
    Two statements say a concept is on a diagram, and both are emitted on purpose. `archvis:ArchNode`
    is the precise one — it distinguishes two drawings of one element and carries geometry where the
    notation has any. `arch:inView` is the coarse one, and it is the one that survives: the node layer
    lives in `graph/views`, which `--views-profile no-views` drops wholesale, and PlantUML has no
    coordinates to put there in the first place. Without the semantic statement, a geometry-free
    publication answers "which diagram shows this" with nothing, and the ArchiMate viewpoint
    conformance shapes — which read `arch:inView` — go quiet rather than failing. See core DD-30.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: order-flow.puml
        - id: fulfilment-flow
          file: fulfilment-flow.puml
      """
    When I convert "order-flow.puml fulfilment-flow.puml" with the index "index.yaml"
    Then the run succeeds
    # One element drawn on both diagrams names both, the property being many-valued.
    And "plantuml/order-domain/element/OrderService" links to "plantuml/order-domain/view/order-flow" via "arch:inView"
    And "plantuml/order-domain/element/OrderService" links to "plantuml/order-domain/view/fulfilment-flow" via "arch:inView"
    # An element drawn on only one names only that one.
    And "plantuml/order-domain/element/PaymentService" links to "plantuml/order-domain/view/order-flow" via "arch:inView"
    And "plantuml/order-domain/element/PaymentService" does not link to "plantuml/order-domain/view/fulfilment-flow" via "arch:inView"
    # The visual layer is still there. This is a pair, not a replacement.
    And the element "plantuml/order-domain/element/OrderService" is depicted in 2 views
    # Semantic, not visual: it has to outlive the views graph to be worth emitting.
    And "plantuml/order-domain/element/OrderService" is stated in the graphs:
      | plantuml/order-domain/graph/model    |
      | plantuml/order-domain/graph/semantic |

  Scenario: A relationship carries its own view membership, with no reification
    A qualified relationship is a resource with `arch:source` and `arch:target`, and `arch:inView` has
    domain `arch:ModelConcept`, which it is. So membership is a plain triple on the relationship —
    no RDF-star annotation and no `rdf:Statement`, which is what the retired `arch:exposedInView`
    definition used to suggest for this case.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: order-flow.puml
      """
    When I convert "order-flow.puml" with the index "index.yaml"
    Then the run succeeds
    And the relationship noted "OrderService__PaymentService__authorises" is depicted in 1 views
    And the relationship noted "OrderService__PaymentService__authorises" links to "plantuml/order-domain/view/order-flow" via "arch:inView"

  Scenario: One model means one set of named graphs
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: order-flow.puml
        - id: fulfilment-flow
          file: fulfilment-flow.puml
      """
    When I convert "order-flow.puml fulfilment-flow.puml" with the index "index.yaml"
    Then the run succeeds
    And the named graphs are:
      | plantuml/order-domain/graph/model      |
      | plantuml/order-domain/graph/semantic   |
      | plantuml/order-domain/graph/views      |
      | plantuml/order-domain/graph/provenance |

  Scenario: The curated model sits in the model graph, not among the lifted facts
    The `arch:Model`, its metamodel conformance, its folders and their ordering are the converter's own
    arrangement — the index is their only input. Keeping them out of `semantic` is what makes a lifted
    fact attributable to the file it came from, and it has to be the same boundary in every notation:
    the `semantic`/`views` line drifted between converters once, silently, because nothing asserted on it.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: order-flow.puml
      """
    When I convert "order-flow.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/model" is stated in the graphs:
      | plantuml/order-domain/graph/model |
    And "plantuml/order-domain/model" has "rdf:type" "https://meta.linked.archi/core#Model"
    And "plantuml/order-domain/model" links to "https://meta.linked.archi/uml/metamodel#UML2" via "arch:modelConformsToMetamodel"
    And the graph "plantuml/order-domain/graph/model" was lifted from:
      | index.yaml |

  Scenario: Metadata attaches to the level it describes
    A title describes the diagram, so it belongs to the view. An author describes the model.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
        title: "Order Domain"
        author: "Commerce Team"
      views:
        - id: order-flow
          file: order-flow.puml
          title: "Order Flow"
        - id: fulfilment-flow
          file: fulfilment-flow.puml
      """
    When I convert "order-flow.puml fulfilment-flow.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/order-flow" has "dct:source" "order-flow.puml"
    And "plantuml/order-domain/view/order-flow" has "dct:title" "Order Flow"
    And "plantuml/order-domain/model" has "dct:title" "Order Domain"
    And "plantuml/order-domain/model" has "dct:creator" "Commerce Team"
    And "plantuml/order-domain/model" has no "dct:source"

  Scenario: An SVG is named after the view it depicts
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: order-flow.puml
        - id: fulfilment-flow
          file: fulfilment-flow.puml
      """
    When I render "order-flow.puml fulfilment-flow.puml" with the index "index.yaml"
    Then the run succeeds
    And the rendered files are:
      | fulfilment-flow.svg |
      | order-flow.svg      |

  @legacy
  Scenario: The flat schema still means one model per file
    Kept for indexes written before models could hold views. Changing its meaning would move
    every IRI in every index that uses it, so the entry id stays the model id and PlantUML
    reuses it as the view id.

    Given a file "index.yaml" containing:
      """
      diagrams:
        - id: order-flow
          file: order-flow.puml
          status: publish
      """
    When I convert "order-flow.puml" with the index "index.yaml"
    Then the run succeeds
    And the model "plantuml/order-flow/model" exists
    And the views are:
      | plantuml/order-flow/view/order-flow |
    And "plantuml/order-flow/model" has "dct:source" "order-flow.puml"

  Scenario: Folders live inside the model namespace
    Every resource a model contains is addressed under the model, folders included, so one query
    finds a model's folders whichever notation produced it.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: order-flow.puml
      """
    When I convert "order-flow.puml" with the index "index.yaml"
    Then the run succeeds
    And every folder IRI starts with "plantuml/order-domain/folder"
    And the folders are:
      | order-domain  |
      | Elements      |
      | Relationships |
      | Views         |

  @bpmn
  Scenario: BPMN emits the same folders as every other notation
    A model has one Elements folder, one Relationships folder and one Views folder, whichever
    notation produced it. Element type is carried by rdf:type, not by folder membership.

    Given a file "intake.bpmn" containing:
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   id="Definitions_1" targetNamespace="https://example.org/bpmn/">
        <process id="Intake" isExecutable="false">
          <task id="Task_Validate" name="Validate order"/>
        </process>
      </definitions>
      """
    And a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: intake
          file: intake.bpmn
      """
    When I convert "intake.bpmn" with the index "index.yaml"
    Then the run succeeds
    And every folder IRI starts with "bpmn/order-domain/folder"
    And the folders are:
      | order-domain  |
      | Elements      |
      | Relationships |
      | Views         |

  @bpmn
  Scenario: BPMN views of one model share the model namespace
    Given a file "intake.bpmn" containing:
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI"
                   xmlns:dc="http://www.omg.org/spec/DD/20100524/DC"
                   id="Definitions_intake" targetNamespace="https://example.org/bpmn/">
        <process id="Intake" isExecutable="false">
          <startEvent id="Start_Order" name="Order received"/>
          <task id="Task_Validate" name="Validate order"/>
          <sequenceFlow id="Flow_1" sourceRef="Start_Order" targetRef="Task_Validate"/>
        </process>
        <bpmndi:BPMNDiagram id="BPMNDiagram_intake">
          <bpmndi:BPMNPlane id="BPMNPlane_intake" bpmnElement="Intake">
            <bpmndi:BPMNShape id="Shape_Start" bpmnElement="Start_Order">
              <dc:Bounds x="100" y="100" width="36" height="36"/>
            </bpmndi:BPMNShape>
            <bpmndi:BPMNShape id="Shape_Validate" bpmnElement="Task_Validate">
              <dc:Bounds x="180" y="80" width="100" height="80"/>
            </bpmndi:BPMNShape>
          </bpmndi:BPMNPlane>
        </bpmndi:BPMNDiagram>
      </definitions>
      """
    And a file "index.yaml" containing:
      """
      models:
        - id: order-domain
          title: "Order Domain"
          views:
            - id: intake
              file: intake.bpmn
              status: publish
      """
    When I convert "intake.bpmn" with the index "index.yaml"
    Then the run succeeds
    And the model "bpmn/order-domain/model" exists
    And the views are:
      | bpmn/order-domain/view/intake |
    And each view is part of the model "bpmn/order-domain/model"
    And there is exactly one element "bpmn/order-domain/element/Task_Validate"
