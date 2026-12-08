# Drawing order in converted views

Recorded 2026-12-05. Not started.

No converter writes `arch-vis:zOrder` (core-vis 0.10). Without it, meta's design decision
DD-45 (*A Node's Drawing Order Is a Number, Among the Nodes Beside It*) draws the nodes of one
place in the order of their IRIs, by code point, the later above, so that every tool draws a view
alike. A converted BPMN view is flat: its pools, lanes, flow nodes and labels are all at the
view's top level, and a node's IRI ends in its DI id. `Participant_…_di` and `Lane_…_di` sort
after `CaptureInformation_di` or `Investigate_di`, so the pool and its lanes are drawn over those
tasks. In sample-models' ArchiSurance, *Handle Claim* shows `Pay_di` and `Validate_di` and hides
the tasks and labels whose ids sort before its lanes and pools. la-gram draws it so, and rdf2docs
with la-gram's renderer: both draw the shapes of one place in that order.

The converters are to write the order the source file gives, as la-gram's ArchiMate exchange
import does (its drawing-order requirement DO-5): where nodes in one place overlap, each gets its
position among its siblings in the file as its zOrder. A BPMN file lists a pool's shape before the
shapes inside it, so the pool is drawn below them. DD-45 stays as it is.

- [ ] BPMN: the `BPMNShape` order of each `BPMNPlane` as the zOrder of the overlapping nodes. A
  label (`arch-vis:LabelNode`) is nested in its shape in the file: it takes its shape's zOrder,
  and its IRI, longer than its shape's, puts it above the shape.
- [ ] ArchiMate exchange: the same, among the children of the view or of one node. Nested nodes
  are already `arch-vis:inNode`, drawn above their container whatever either's zOrder, so this
  orders siblings only, such as a Grouping drawn behind elements it overlaps without holding them.
- [ ] Structurizr and PlantUML: check whether their views place nodes that overlap.
- [ ] Tests per converter: a pool before its tasks, overlapping, gives the pool the lower zOrder;
  nodes that overlap none get none. A Gherkin scenario in `spec/` for the BPMN CLI.
- [ ] Convert order-domain in sample-models again, from the BPMN files beside it, and check in
  la-gram and in rdf2docs that every task shows above its pool and lanes. ArchiSurance's and VIO's
  BPMN parts have no inputs in sample-models (decision confirmed on 2026-12-05: only ArchiSurance's
  ArchiMate part is converted again there).
- [ ] Say what is written in [BPMN](../docs/converters/bpmn.md) and
  [ArchiMate](../docs/converters/archimate.md), and in the CHANGELOG.
