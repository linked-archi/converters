@bpmn
Feature: A data association keeps both of its ends
  BPMN writes one end of a data association as a child element and leaves the other to
  containment. A `dataOutputAssociation` nested in an activity names only where the data goes —
  the source *is* the enclosing activity — and a `dataInputAssociation` is the mirror.

  Nothing in the metamodel expresses that, so the generic reference-resolving path read the child
  and left the other end empty. It matters because `bpmn/onto` declares `DataAssociation` an
  `arch:QualifiedRelationship`, and `core-shapes#QualifiedRelationshipShape` requires exactly one
  `arch:source` and one `arch:target` — so a data association was published as a relationship with
  one endpoint missing, and validation reported it long after the file was out of reach.

  Background:
    Given a file "orders.bpmn" containing:
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:arch="https://meta.linked.archi/core#"
                   id="Definitions_1" targetNamespace="https://example.org/bpmn/">
        <process id="Process_1" name="Order capture" isExecutable="true">

          <dataObjectReference id="DataObjectReference_1" name="Order" dataObjectRef="DataObject_1"/>
          <dataObject id="DataObject_1" name="Order"/>

          <userTask id="UserTask_1" name="Capture order">
            <ioSpecification id="IoSpec_1">
              <dataOutput id="DataOutput_1" name="captured"/>
              <outputSet id="OutputSet_1"/>
            </ioSpecification>

            <dataOutputAssociation id="DataOutputAssociation_1">
              <targetRef>DataObjectReference_1</targetRef>
            </dataOutputAssociation>

            <dataOutputAssociation id="DataOutputAssociation_2">
              <sourceRef>DataOutput_1</sourceRef>
              <targetRef>DataObjectReference_1</targetRef>
            </dataOutputAssociation>

            <dataInputAssociation id="DataInputAssociation_1">
              <sourceRef>DataObjectReference_1</sourceRef>
            </dataInputAssociation>
          </userTask>

        </process>
      </definitions>
      """

  Scenario: The activity that owns a dataOutputAssociation is its source
    When I convert "orders.bpmn"
    Then the run succeeds
    And "bpmn/orders/relationship/DataOutputAssociation_1" links to "bpmn/orders/element/UserTask_1" via "arch:source"
    And "bpmn/orders/relationship/DataOutputAssociation_1" links to "bpmn/orders/element/DataObjectReference_1" via "arch:target"

  Scenario: The activity that owns a dataInputAssociation is its target
    When I convert "orders.bpmn"
    Then the run succeeds
    And "bpmn/orders/relationship/DataInputAssociation_1" links to "bpmn/orders/element/UserTask_1" via "arch:target"
    And "bpmn/orders/relationship/DataInputAssociation_1" links to "bpmn/orders/element/DataObjectReference_1" via "arch:source"

  Scenario: An end the file states explicitly is left alone
    The specification permits `sourceRef` on a `dataOutputAssociation`, pointing at one of the
    activity's data outputs — which is more precise than the activity. Only silence is filled;
    adding to it would give the relationship two sources and break the shape from the other side.

    When I convert "orders.bpmn"
    Then the run succeeds
    And "bpmn/orders/relationship/DataOutputAssociation_2" links to "bpmn/orders/element/DataOutput_1" via "arch:source"
    And "bpmn/orders/relationship/DataOutputAssociation_2" does not link to "bpmn/orders/element/UserTask_1" via "arch:source"
