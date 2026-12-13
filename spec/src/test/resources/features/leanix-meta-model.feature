@leanix
Feature: A LeanIX export says which meta model it was shaped by

  SAP publishes two LeanIX meta models and both are live, so `lmm:` v4 and `lmm3:` v3 are both
  published namespaces this converter can target. Which one applies is an **input**, because nothing
  in a GraphQL export states it: `--meta-model v3 | v4`, defaulting to v4.

  Getting it wrong used to be silent in the place that mattered and loud in the place that did not. A
  v3 workspace's model claimed `lmmmm:LeanIXv4` — false, and nothing said so — while its `UserGroup`
  and `Project` fact sheets each produced an "unknown type" warning, which reads as a defect in the
  export rather than as the converter having been pointed at the wrong vocabulary.

  The four types v4 replaced are renames with changed semantics rather than aliases: `UserGroup`
  became `Organization`, `Project` became `Initiative`, `Process` became a `BusinessContext` subtype,
  `TechPlatform` became `Platform`. So nothing is mapped across, and `Process` and `Product` are
  classes in *both* documents with different definitions — which is why the namespace is chosen once
  for the run rather than inferred per fact sheet.

  Background:
    Given a file "factsheets.json" containing:
      """
      {
        "leanixExport": "v1",
        "factSheetTypes": ["Application", "UserGroup", "ITComponent"],
        "factSheets": [
          { "id": "app-1", "type": "Application", "displayName": "Payments",
            "status": "ACTIVE", "completion": 0.83,
            "lifecycle": { "current": "active", "phases": [] },
            "relations": [
              { "id": "r1", "type": "relApplicationToITComponent",
                "targetId": "itc-1", "targetType": "ITComponent" }
            ] },
          { "id": "itc-1", "type": "ITComponent", "displayName": "PostgreSQL 16",
            "status": "ACTIVE",
            "relations": [
              { "id": "r2", "type": "relITComponentToApplication",
                "targetId": "app-1", "targetType": "Application" }
            ] },
          { "id": "ug-1", "type": "UserGroup", "displayName": "Finance Users" }
        ]
      }
      """

  # ── v4, the default ───────────────────────────────────────────────────────

  Scenario: Without the option a workspace is taken to be v4
    A workspace created in the last few years is v4 and says nothing about it, so v4 is what costs
    the fewest people an option.

    When I convert "factsheets.json" with "--model-id acme"
    Then the run succeeds
    And "leanix/acme/model" links to "lmmmm:LeanIXv4" via "arch:modelConformsToMetamodel"
    And "leanix/acme/element/app-1" links to "lmm:Application" via "rdf:type"
    And "leanix/acme/element/app-1" links to "lmm:FactSheet" via "rdf:type"

  Scenario: A v4 relationship reaches its published class
    When I convert "factsheets.json" with "--model-id acme"
    Then the run succeeds
    And there are exactly 1 relationships
    And the relationship identified "r1" has "rdf:type" "https://meta.linked.archi/leanix/onto#Uses"

  # ── v3 ────────────────────────────────────────────────────────────────────

  Scenario: --meta-model v3 types fact sheets in the v3 namespace and conforms to the v3 metamodel
    Three things move together, because they are one decision: the class namespace, the root class,
    and the metamodel the model declares conformance to.

    When I convert "factsheets.json" with "--model-id acme --meta-model v3"
    Then the run succeeds
    And "leanix/acme/model" links to "lmm3mm:LeanIXv3" via "arch:modelConformsToMetamodel"
    And "leanix/acme/model" does not link to "lmmmm:LeanIXv4" via "arch:modelConformsToMetamodel"
    And "leanix/acme/element/app-1" links to "lmm3:Application" via "rdf:type"
    And "leanix/acme/element/app-1" links to "lmm3:FactSheet" via "rdf:type"
    And "leanix/acme/element/app-1" is not an "lmm:FactSheet"
    And "leanix/acme/element/app-1" is not an "lmm:Application"

  Scenario: A v3-only type is a class under v3, not a fall-back
    `UserGroup` is what v3 calls the organizational fact sheet. Under v3 it is simply a published
    class, and the run has nothing to warn about.

    When I convert "factsheets.json" with "--model-id acme --meta-model v3"
    Then the run succeeds
    And "leanix/acme/element/ug-1" links to "lmm3:UserGroup" via "rdf:type"
    And the output does not mention "'UserGroup' is not a fact sheet type"

  Scenario: A v3 relationship carries no LeanIX class, because v3 publishes none
    The v3 manifest is deliberately thin — fact sheet classes only. The v4 relationship classes are
    not borrowed: every endpoint shape names v4 classes at both ends, so an `lmm:Uses` between
    two `lmm3:Application`s would be a validation violation rather than a richer graph.

    When I convert "factsheets.json" with "--model-id acme --meta-model v3"
    Then the run succeeds
    And there are exactly 1 relationships
    And the relationship identified "r1" is not an "https://meta.linked.archi/leanix/onto#Uses"
    And the relationship identified "r1" is not an "https://meta.linked.archi/leanix/v3/onto#Uses"
    And the relationship identified "r1" has "rdf:type" "https://meta.linked.archi/core#QualifiedRelationship"
    And the relationship identified "r1" has "dct:type" "relApplicationToITComponent"
    And the relationship identified "r1" has "dct:type" "relITComponentToApplication"
    And "leanix/acme/element/app-1" has "arch:hasQualifiedRelationship" "https://example.org/la/leanix/acme/relationship/uses--app-1--itc-1"
    And the output mentions "Meta Model v3 publishes no relationships"

  Scenario: The two records LeanIX writes per edge still collapse to one relationship under v3
    LeanIX writes a relation as a field on *both* fact sheets, so an export scoped to both types
    contains the edge twice. The v4 relationship table is still used as a de-duplication and
    direction oracle whatever the meta model — it asserts nothing, and ignoring it would double
    every edge.

    The relationship IRI keeps the published name for the same reason, which is why an edge holds the
    same address across a v3 → v4 migration: the one part of the graph that need not move when a
    workspace upgrades.

    When I convert "factsheets.json" with "--model-id acme --meta-model v3"
    Then the run succeeds
    And there are exactly 1 relationships
    And the relationship identified "r1" has "arch:source" "https://example.org/la/leanix/acme/element/app-1"
    And the relationship identified "r1" has "arch:target" "https://example.org/la/leanix/acme/element/itc-1"

  Scenario: Attributes still land on the published lmm: terms under v3
    Status, completion, tags, subscriptions and lifecycle are platform features rather than meta
    model versions, and `lmm:` is the only place they are declared. They attach through
    `arch:domainIncludes`, which entails no type, so this does not quietly make a v3 fact sheet a v4
    one — which the typing scenario above already checked.

    When I convert "factsheets.json" with "--model-id acme --meta-model v3"
    Then the run succeeds
    And "leanix/acme/element/app-1" links to "lmm:StatusActive" via "lmm:factSheetStatus"
    And "leanix/acme/element/app-1" links to "ap:Active" via "ap:atLifecycleStage"

  # ── Pointing it at the wrong version ──────────────────────────────────────

  Scenario: A v3 export converted as v4 is told which version it belongs to
    The message names `--meta-model`, not `--type-mapping`. A type the other version declares is
    almost never a custom type, and offering the mapping remedy would send the author to fix the
    wrong thing.

    When I convert "factsheets.json" with "--model-id acme"
    Then the run succeeds
    And the output mentions "'UserGroup' is not a fact sheet type the published LeanIX v4 ontology declares"
    And the output mentions "re-run with --meta-model v3"

  Scenario: A v4 export converted as v3 is told the same, the other way round
    Given a file "v4-only.json" containing:
      """
      {
        "leanixExport": "v1",
        "factSheets": [
          { "id": "org-1", "type": "Organization", "displayName": "Finance" }
        ]
      }
      """
    When I convert "v4-only.json" with "--model-id acme --meta-model v3"
    Then the run succeeds
    And the output mentions "re-run with --meta-model v4"
    And the output mentions "lmm3:FactSheet only"

  Scenario: A type in neither version's class list is still offered the mapping remedy
    The two messages are different because the fixes are different: a wrong version is one flag, a
    custom type is a mapping entry.

    Given a file "custom.json" containing:
      """
      {
        "leanixExport": "v1",
        "factSheets": [
          { "id": "cc-1", "type": "CostCentre", "displayName": "CC-4711" }
        ]
      }
      """
    When I convert "custom.json" with "--model-id acme --meta-model v3"
    Then the run succeeds
    And the output mentions "map it with --type-mapping under 'elements:' keyed 'CostCentre'"
    And the output does not mention "re-run with --meta-model"

  Scenario: An unknown version stops the run rather than defaulting to v4
    A typo in a pipeline variable should not silently convert a v3 workspace as v4 — which is the
    outcome this option exists to prevent.

    Bad input rather than a defect, so it gets one `[ERROR]` line and exit code 2 rather than a stack
    trace.

    When I convert "factsheets.json" with "--model-id acme --meta-model v5"
    Then the run fails with exit code 2
    And the output mentions "[ERROR] Unknown --meta-model 'v5'. Accepted: v3 | v4"
    And nothing is written

  # ── The escape hatch ──────────────────────────────────────────────────────

  Scenario: A type mapping wins over the meta model, for a workspace mid-migration
    Name the v4 class for each type already reworked; the v3 root stays underneath it, so the export
    is still described as what it is.

    Given a file "mapping.yml" containing:
      """
      elements:
        UserGroup: https://meta.linked.archi/leanix/onto#Organization
      relationships:
        Uses: https://example.org/vocab#DependsOn
      """
    When I convert "factsheets.json" with "--model-id acme --meta-model v3 --type-mapping mapping.yml"
    Then the run succeeds
    And "leanix/acme/element/ug-1" links to "lmm:Organization" via "rdf:type"
    And "leanix/acme/element/ug-1" links to "lmm3:FactSheet" via "rdf:type"
    And the relationship identified "r1" has "rdf:type" "https://example.org/vocab#DependsOn"

  # ── mapping-report ────────────────────────────────────────────────────────

  Scenario: mapping-report reports against the version it is given
    When I report the mapping of "factsheets.json" with "--meta-model v3"
    Then the run succeeds
    And the output mentions "Reporting against LeanIX Meta Model v3 (lmm3:)"
    And the output mentions "lmm3:UserGroup"

  Scenario: Under v3 a relation is n/a rather than a fall-back, so --fail-on-unmapped stays usable
    There is no class to reach and no mapping is missing, so reporting these as failures would make
    the gate unusable for a v3 workspace: it would always fail, and an always-red gate is switched
    off rather than fixed.

    When I report the mapping of "factsheets.json" with "--meta-model v3 --fail-on-unmapped"
    Then the run succeeds
    And the output mentions "Meta Model v3 publishes no relationships"
    And the output mentions "0 falling back"

  Scenario: Under v4 the same export fails the gate, because its types really are unmapped
    When I report the mapping of "factsheets.json" with "--fail-on-unmapped"
    Then the run fails with exit code 1
    And the output mentions "FALLBACK"
    And the output mentions "a v3 type"
