@flags
Feature: A flag means what it says

  Several options default to on and can be switched off with the `--no-` form. Picocli treats
  the positive form of a negatable option as a *toggle* unless a fallback value is declared, so
  `--include-di` used to disable DI and the views graph vanished without a word — including in
  the playground, which passes it explicitly.

  Background:
    Given a file "process.bpmn" containing:
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI"
                   xmlns:dc="http://www.omg.org/spec/DD/20100524/DC"
                   id="Definitions_1" targetNamespace="https://example.org/bpmn/">
        <process id="Fulfilment" isExecutable="false">
          <startEvent id="Start" name="Order received"/>
          <task id="Task_Validate" name="Validate order"/>
          <sequenceFlow id="Flow_1" sourceRef="Start" targetRef="Task_Validate"/>
        </process>
        <bpmndi:BPMNDiagram id="BPMNDiagram_1">
          <bpmndi:BPMNPlane id="BPMNPlane_1" bpmnElement="Fulfilment">
            <bpmndi:BPMNShape id="Shape_Start" bpmnElement="Start">
              <dc:Bounds x="100" y="100" width="36" height="36"/>
            </bpmndi:BPMNShape>
          </bpmndi:BPMNPlane>
        </bpmndi:BPMNDiagram>
      </definitions>
      """

  Scenario: Diagram interchange is emitted by default
    When I convert "process.bpmn"
    Then the run succeeds
    And the named graphs include "bpmn/process/graph/views"

  Scenario: --include-di keeps it on rather than toggling it off
    When I convert "process.bpmn" with "--include-di"
    Then the run succeeds
    And the named graphs include "bpmn/process/graph/views"

  Scenario: --no-include-di is the way to leave it out
    When I convert "process.bpmn" with "--no-include-di"
    Then the run succeeds
    And the named graphs do not include "bpmn/process/graph/views"
    But the named graphs include "bpmn/process/graph/semantic"
