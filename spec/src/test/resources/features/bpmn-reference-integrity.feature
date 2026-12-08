@bpmn
Feature: A reference the file gets wrong is reported, not published
  The CMOF declares what every BPMN cross-reference must point at — `Lane::flowNodeRefs` is a
  `FlowNode` — and nothing in the XML schema enforces it. So a file can name the wrong kind of
  thing, or nothing at all, and both used to pass through unremarked.

  They need different answers. A reference that resolves to the wrong kind of thing is kept, because
  it does resolve and the author may have meant something by it. A reference that resolves to nothing
  is dropped, because every IRI in the notation layer is minted as `{base}#{id}` and re-minted into
  the model namespace from a table of the document's *subjects* — so a target that is never a subject
  slipped through as a raw fragment IRI, in a namespace the model does not own.

  Neither fails the run. Both are defects in the file, its author can fix them, and a usable graph
  can still be written.

  Background:
    Given a file "review.bpmn" containing:
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   id="Definitions_1" targetNamespace="https://example.org/bpmn/">
        <process id="Process_1" name="Content review" isExecutable="true">

          <laneSet id="LaneSet_1">
            <lane id="Lane_1" name="Content manager">
              <flowNodeRef>Task_1</flowNodeRef>
              <flowNodeRef>DataObjectReference_1</flowNodeRef>
              <flowNodeRef>Task_Absent</flowNodeRef>
            </lane>
          </laneSet>

          <task id="Task_1" name="Review content"/>

          <dataObjectReference id="DataObjectReference_1" name="Article" dataObjectRef="DataObject_1"/>
          <dataObject id="DataObject_1" name="Article"/>

        </process>
      </definitions>
      """

  Scenario: A lane member that cannot be in a lane is kept and reported
    When I convert "review.bpmn"
    Then the run succeeds
    And the output mentions "rather than a FlowNode"
    And the output mentions "DataObjectReference_1"
    And "bpmn/review/element/Lane_1" links to "bpmn/review/element/DataObjectReference_1" via "bpmn:flowNodeRefs"

  Scenario: A reference to something absent is dropped and reported
    When I convert "review.bpmn"
    Then the run succeeds
    And the output mentions "not in this file"
    And the output mentions "Task_Absent"
    And no IRI in the graph contains "Task_Absent"

  Scenario: A well-formed reference is kept without comment
    When I convert "review.bpmn"
    Then the run succeeds
    And "bpmn/review/element/Lane_1" links to "bpmn/review/element/Task_1" via "bpmn:flowNodeRefs"
