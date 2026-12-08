@bpmn @di
Feature: The label of a shape or an edge is a label node in its view

  BPMN keeps the position of a label separately from the position of the thing it labels, because a
  tool lets an author drag the text away from the shape. `BPMNShape-label` and `BPMNEdge-label` carry
  that, and both are composite properties of the shape and the edge — so a `BPMNLabel` sits one level
  below the plane's `planeElement` list.

  The DI walk enumerated only that list. A label was therefore never entered into the remap table, and
  three defects followed from the single omission: it kept its raw parse-time IRI, outside the model
  namespace altogether; it had no `archvis:view`; and it was typed `archvis:ArchNode`, which asserts
  that it depicts a model element, when a label depicts nothing.

  Only the second was visible, and only because the converter's self-check asked for it — 447
  incomplete nodes across 20 diagrams, every one a label. It stayed hidden because the *shape's* node
  was always correct, so no assertion about shapes could catch it.

  Background:
    Given a file "labelled.bpmn" containing:
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI"
                   xmlns:dc="http://www.omg.org/spec/DD/20100524/DC"
                   xmlns:di="http://www.omg.org/spec/DD/20100524/DI"
                   id="Definitions_1" targetNamespace="https://example.org/bpmn/">

        <process id="Process_1" name="Approval" isExecutable="false">
          <startEvent id="StartEvent_1" name="Order received"/>
          <userTask id="UserTask_1" name="Approve order"/>
          <sequenceFlow id="Flow_1" name="approved" sourceRef="StartEvent_1" targetRef="UserTask_1"/>
        </process>

        <bpmndi:BPMNDiagram id="BPMNDiagram_1">
          <bpmndi:BPMNPlane id="BPMNPlane_1" bpmnElement="Process_1">
            <bpmndi:BPMNShape id="Shape_Start" bpmnElement="StartEvent_1">
              <dc:Bounds x="100" y="100" width="36" height="36"/>
              <bpmndi:BPMNLabel id="Label_Start">
                <dc:Bounds x="82" y="140" width="72" height="14"/>
              </bpmndi:BPMNLabel>
            </bpmndi:BPMNShape>
            <bpmndi:BPMNShape id="Shape_Task" bpmnElement="UserTask_1">
              <dc:Bounds x="200" y="80" width="100" height="80"/>
            </bpmndi:BPMNShape>
            <bpmndi:BPMNEdge id="Edge_Flow1" bpmnElement="Flow_1" sourceElement="Shape_Start" targetElement="Shape_Task">
              <di:waypoint x="136" y="118"/>
              <di:waypoint x="200" y="118"/>
              <bpmndi:BPMNLabel id="Label_Flow1">
                <dc:Bounds x="150" y="96" width="48" height="14"/>
              </bpmndi:BPMNLabel>
            </bpmndi:BPMNEdge>
          </bpmndi:BPMNPlane>
        </bpmndi:BPMNDiagram>
      </definitions>
      """

  Scenario: A label is a LabelNode, in the view, addressed inside the model namespace
    All three defects at once, on both carriers. `archvis:LabelNode` is the class for a node that
    positions text rather than depicting an element, and it is what distinguishes a label from the
    shape it belongs to. A label has no life outside its owner, so it is a part of it, named under
    it: `{node}-label` or `{link}-label` (DD-41).

    When I convert "labelled.bpmn" with "--include-di"
    Then the run succeeds
    And "bpmn/labelled/view/BPMNDiagram_1#node-Shape_Start-label" has "rdf:type" "https://meta.linked.archi/core-vis#LabelNode"
    And "bpmn/labelled/view/BPMNDiagram_1#link-Edge_Flow1-label" has "rdf:type" "https://meta.linked.archi/core-vis#LabelNode"
    And "bpmn/labelled/view/BPMNDiagram_1#node-Shape_Start-label" is not an "https://meta.linked.archi/core-vis#ArchNode"
    And "bpmn/labelled/view/BPMNDiagram_1#link-Edge_Flow1-label" is not an "https://meta.linked.archi/core-vis#ArchNode"
    And "bpmn/labelled/view/BPMNDiagram_1#node-Shape_Start-label" links to "bpmn/labelled/view/BPMNDiagram_1" via "archvis:view"
    And "bpmn/labelled/view/BPMNDiagram_1#link-Edge_Flow1-label" links to "bpmn/labelled/view/BPMNDiagram_1" via "archvis:view"
    # The label used to be the only thing the converter addressed outside its own namespace.
    And no IRI in the graph contains "/#Label_"

  Scenario: The self-check no longer reports the diagram as incomplete
    The observable form of the defect. The warning was the converter reporting its own bug, in the
    words it asks a user to send upstream, so a clean run is the thing to assert.

    When I convert "labelled.bpmn" with "--include-di"
    Then the run succeeds
    And the output does not mention "structurally incomplete"
    And the output does not mention "missing archvis:view"

  Scenario: A shape says which label is its own
    A label positions its owner's text, so the graph has to say whose text it is — otherwise the
    bounds describe the position of nothing identifiable.

    When I convert "labelled.bpmn" with "--include-di"
    Then the run succeeds
    And "bpmn/labelled/view/BPMNDiagram_1#node-Shape_Start" links to "bpmn/labelled/view/BPMNDiagram_1#node-Shape_Start-label" via "archvis:label"

  Scenario: An edge says which label is its own, too
    core-vis declares `archvis:label` on `arch-vis:DiagElement`, which a `Link` is as well as a
    `Node`, so an edge's label is reached the way a shape's is — beside the notation-native
    `bpmndi:label`, which stays.

    When I convert "labelled.bpmn" with "--include-di"
    Then the run succeeds
    And "bpmn/labelled/view/BPMNDiagram_1#link-Edge_Flow1" links to "bpmn/labelled/view/BPMNDiagram_1#link-Edge_Flow1-label" via "archvis:label"
    And "bpmn/labelled/view/BPMNDiagram_1#link-Edge_Flow1" links to "bpmn/labelled/view/BPMNDiagram_1#link-Edge_Flow1-label" via "bpmndi:label"

  Scenario: A label keeps the geometry it exists to carry
    The other candidate fix was to drop the node, on the grounds that a label has no independent
    identity. This is what that would have lost: the text of the start event sits below and wider than
    the 36x36 circle, and nothing else in the graph records where.

    When I convert "labelled.bpmn" with "--include-di"
    Then the run succeeds
    And "bpmn/labelled/view/BPMNDiagram_1#node-Shape_Start-label" has "archvis:bounds-x" "82.0"
    And "bpmn/labelled/view/BPMNDiagram_1#node-Shape_Start-label" has "archvis:bounds-y" "140.0"
    And "bpmn/labelled/view/BPMNDiagram_1#node-Shape_Start-label" has "archvis:bounds-w" "72.0"
