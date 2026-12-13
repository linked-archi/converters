@identity @flags
Feature: An identifier a source gives is said once, as dcterms:identifier

  A converter writes the identifier its source gives a thing as dcterms:identifier, and under no
  other term. A skos:notation is a name a converter composes for a thing its source does not
  identify: a PlantUML arrow, a Backstage relation. ADR 0012.

  One option switches both on and off, --emit-identifiers. Up to release 1.3.0 it was called
  --emit-skos-notation, and that name is still accepted.

  Background:
    Given a file "shop.puml" containing:
      """
      @startuml
      class Alpha
      class Beta
      Alpha --> Beta: owns
      @enduml
      """
    And a file "catalog.yaml" containing:
      """
      apiVersion: backstage.io/v1alpha1
      kind: Component
      metadata:
        name: order-service
        namespace: default
      spec:
        type: service
        lifecycle: production
        owner: group:default/commerce
      """
    And a file "process.bpmn" containing:
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   id="Definitions_1" targetNamespace="https://example.org/bpmn/">
        <process id="Fulfilment" isExecutable="false">
          <startEvent id="Start" name="Order received"/>
          <task id="Task_Validate" name="Validate order"/>
          <sequenceFlow id="Flow_1" sourceRef="Start" targetRef="Task_Validate"/>
        </process>
      </definitions>
      """

  Scenario: A PlantUML element and view are identified; an arrow is named
    PlantUML gives an element a name to refer to it by and gives an arrow none, so the element has an
    identifier and the arrow the name composed for it (ADR 0005).

    When I convert "shop.puml"
    Then the run succeeds
    And "plantuml/shop/element/Alpha" has "dct:identifier" "Alpha"
    And "plantuml/shop/element/Alpha" has no "skos:notation"
    And "plantuml/shop/view/shop" has "dct:identifier" "shop"
    And "plantuml/shop/view/shop" has no "skos:notation"
    And the relationship noted "Alpha__Beta__owns" has "skos:prefLabel" "owns"

  Scenario Outline: Switched off, under either name, neither is written
    When I convert "shop.puml" with "<option>"
    Then the run succeeds
    And "plantuml/shop/element/Alpha" has no "dct:identifier"
    And "plantuml/shop/element/Alpha" has no "skos:notation"
    And "plantuml/shop/view/shop" has no "dct:identifier"
    And there are exactly 1 relationships

    Examples:
      | option                  |
      | --no-emit-identifiers   |
      | --no-emit-skos-notation |

  Scenario: A Backstage entity's name is its identifier; a relation is named
    When I convert "catalog.yaml"
    Then the run succeeds
    And "backstage/catalog/element/component/default/order-service" has "dct:identifier" "order-service"
    And "backstage/catalog/element/component/default/order-service" has no "skos:notation"
    And the relationship noted "ownedBy--component-default-order-service--group-default-commerce" has "rdf:type" "https://meta.linked.archi/core#QualifiedRelationship"

  Scenario: A BPMN id stays bpmn:id unless the option asks for the shared term
    When I convert "process.bpmn"
    Then the run succeeds
    And "bpmn/process/element/Task_Validate" has "bpmn:id" "Task_Validate"
    And "bpmn/process/element/Task_Validate" has no "dct:identifier"
    And "bpmn/process/element/Task_Validate" has no "skos:notation"

  Scenario Outline: With the option, under either name, a BPMN id is the identifier in its place
    When I convert "process.bpmn" with "<option>"
    Then the run succeeds
    And "bpmn/process/element/Task_Validate" has "dct:identifier" "Task_Validate"
    And "bpmn/process/element/Task_Validate" has no "bpmn:id"
    And "bpmn/process/element/Task_Validate" has no "skos:notation"

    Examples:
      | option               |
      | --emit-identifiers   |
      | --emit-skos-notation |
