# LeanIX TriG export for the workspace

Recorded 2026-11-30. A LeanIX aggregate parsed as TriG but Linked.Archi Workspace
refused to open it. The model, semantic and conversion provenance graphs used
the model namespace. A fourth graph held nine statements about a downstream
enrichment activity, including the ontology version and query source.

Verified 2026-12-02 with an invented export on the downstream pipeline's pinned
image (`leanix2linkedarchi 1.3.0-SNAPSHOT`). Direct conversion emitted three
model partitions. The merge and the enrichment of the semantic graph kept the
same graph IRIs. The subsequent provenance query wrote nine statements into
`graph/derivation-provenance` outside the model namespace. Workspace reproduced
the rejection on that aggregate.

- [x] Include enrichment in the per-model editor download. The downstream
  publisher routes lifted facts into each model's `graph/semantic` and puts
  the tag-group derivation and vocabulary version alongside conversion metadata
  in that model's `graph/provenance`. The catalogue labels the per-model
  `rdf/models/<model-id>.trig` link **Editor TriG**. Merging the per-model files
  produces the combined TriG for aggregation.
- [x] Add a CLI regression for the exact graph IRIs and conversion provenance
  when the export includes diagrams. The publisher's offline test also checks
  the lifted data and derivation record in both TriG outputs of a one-model run.
- [x] Verify that the publisher's enriched TriG opens and saves in Workspace
  and la-gram with LeanIX Meta Model v4. Check the conversion and derivation
  activities, version and source links, and the lifted facts. Verify scoping
  with a synthetic run with multiple models.

See [LeanIX provenance mapping](../docs/converters/leanix.md) and
[graph serialization](../docs/architecture/serialization.md).
