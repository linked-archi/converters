@leanix
Feature: A relationship can be reached, and says which predicate it stands for
  Core describes four representations for every relationship: the resource itself, a **qualified
  predicate** from the source element to it, an optional **direct triple** between the endpoints, and
  `rdf:reifies` bridging the direct triple back to the resource. `arch:source` points *out* of the
  resource, so the qualified predicate is the only way in — without it, everything the resource
  carries is reachable only by scanning every `arch:source` in the graph.

  Which predicate to use is not a free choice. A `qualifiedPredicates:` entry wins. Failing that the
  published one applies — but *only* while the relationship still carries the published class that
  predicate was declared against. `relationships:` **replaces** a class rather than adding to it, so a
  LeanIX edge retyped to `am:Serving` no longer answers to `lmm:qualifiedUses`, whose
  `rdfs:range` names `lmm:Uses`. That is not a cosmetic mismatch: `rdfs:range` is an entailment,
  so a reasoner would infer `lmm:Uses` straight back onto the resource and quietly undo the
  retyping the mapping asked for. Where the published predicate cannot apply,
  `arch:hasQualifiedRelationship` does — its range is `arch:QualifiedRelationship`, which every
  relationship carries.

  Background:
    Given a file "factsheets.json" containing:
      """
      {
        "leanixExport": "v1",
        "factSheetTypes": ["Application", "ITComponent"],
        "factSheets": [
          { "id": "app-1", "type": "Application", "displayName": "Payments",
            "status": "ACTIVE",
            "relations": [
              { "id": "r1", "type": "relApplicationToITComponent",
                "targetId": "itc-1", "targetType": "ITComponent" }
            ] },
          { "id": "itc-1", "type": "ITComponent", "displayName": "PostgreSQL 16",
            "status": "ACTIVE" }
        ]
      }
      """

  # ── The published vocabulary, untouched ───────────────────────────────────

  Scenario: An unmapped relationship uses the published qualified predicate
    Nothing has retyped this edge, so the published class and the published predicate agree and the
    predicate is the informative one.
    When I convert "factsheets.json" with "--model-id acme"
    Then the run succeeds
    And the relationship identified "r1" has "rdf:type" "https://meta.linked.archi/leanix/onto#Uses"
    And "leanix/acme/element/app-1" links to the relationship identified "r1" via "lmm:qualifiedUses"
    And every relationship is reachable from its source

  Scenario: The bridge is a real triple term hanging off the relationship
    When I convert "factsheets.json" with "--model-id acme --emit-direct-rel-triples"
    Then the run succeeds
    And "leanix/acme/element/app-1" links to "leanix/acme/element/itc-1" via "lmm:uses"
    And every direct triple is bridged to its relationship

  # ── Retyped into another vocabulary ───────────────────────────────────────

  Scenario: Retyping without a qualified predicate falls back to the core predicate
    The published predicate is withheld here rather than reused: its range is the class the retyping
    replaced. The fallback keeps the relationship reachable, and the run says what to add to get a
    predicate that also says of what kind.
    Given a file "retype.yml" containing:
      """
      relationships:
        relApplicationToITComponent: https://meta.linked.archi/archimate3/onto#Serving
      """
    When I convert "factsheets.json" with "--model-id acme --type-mapping retype.yml"
    Then the run succeeds
    And the relationship identified "r1" has "rdf:type" "https://meta.linked.archi/archimate3/onto#Serving"
    And the relationship identified "r1" is not an "https://meta.linked.archi/leanix/onto#Uses"
    And "leanix/acme/element/app-1" links to the relationship identified "r1" via "arch:hasQualifiedRelationship"
    And "leanix/acme/element/app-1" does not link to the relationship identified "r1" via "lmm:qualifiedUses"
    And every relationship is reachable from its source
    And the output mentions "qualifiedPredicates:"

  Scenario: Retyping with a qualified predicate uses the one the mapping names
    Class and predicate agree again, both in ArchiMate, so nothing is lost by the retyping.
    Given a file "retype.yml" containing:
      """
      relationships:
        relApplicationToITComponent: https://meta.linked.archi/archimate3/onto#Serving
      qualifiedPredicates:
        relApplicationToITComponent: https://meta.linked.archi/archimate3/onto#qualifiedServing
      """
    When I convert "factsheets.json" with "--model-id acme --type-mapping retype.yml"
    Then the run succeeds
    And "leanix/acme/element/app-1" links to the relationship identified "r1" via "am:qualifiedServing"
    And "leanix/acme/element/app-1" does not link to the relationship identified "r1" via "arch:hasQualifiedRelationship"
    And every relationship is reachable from its source
    And the output does not mention "qualifiedPredicates:"

  Scenario: A retyped relationship gets no direct triple until a predicate is named
    Unlike the qualified route there is no generic core predicate for the direct triple, so the
    shortcut is simply absent. Nothing is lost — the resource still carries the statement — and the
    alternative would be emitting `lmm:uses` between two elements the mapping made ArchiMate.
    Given a file "retype.yml" containing:
      """
      relationships:
        relApplicationToITComponent: https://meta.linked.archi/archimate3/onto#Serving
      """
    When I convert "factsheets.json" with "--model-id acme --type-mapping retype.yml --emit-direct-rel-triples"
    Then the run succeeds
    And "leanix/acme/element/app-1" does not link to "leanix/acme/element/itc-1" via "lmm:uses"
    And every relationship is reachable from its source

  Scenario: Naming the predicate restores the direct triple and its bridge
    Given a file "retype.yml" containing:
      """
      relationships:
        relApplicationToITComponent: https://meta.linked.archi/archimate3/onto#Serving
      predicates:
        relApplicationToITComponent: https://meta.linked.archi/archimate3/onto#serves
      qualifiedPredicates:
        relApplicationToITComponent: https://meta.linked.archi/archimate3/onto#qualifiedServing
      """
    When I convert "factsheets.json" with "--model-id acme --type-mapping retype.yml --emit-direct-rel-triples"
    Then the run succeeds
    And "leanix/acme/element/app-1" links to "leanix/acme/element/itc-1" via "am:serves"
    And every direct triple is bridged to its relationship
    And every relationship is reachable from its source

  # ── Mapping keys ──────────────────────────────────────────────────────────

  Scenario: A predicate mapping is found by the canonical name too
    The mapping file promises that `relationships:`, `predicates:` and `qualifiedPredicates:` are all
    matched against the declared field name first and the resolved canonical name second. Only
    `relationships:` used to honour the second half, so a mapping keyed `Uses` retyped the edge
    while its predicate entry was silently ignored — leaving exactly the mismatch above.
    Given a file "retype.yml" containing:
      """
      relationships:
        Uses: https://meta.linked.archi/archimate3/onto#Serving
      qualifiedPredicates:
        Uses: https://meta.linked.archi/archimate3/onto#qualifiedServing
      """
    When I convert "factsheets.json" with "--model-id acme --type-mapping retype.yml"
    Then the run succeeds
    And the relationship identified "r1" has "rdf:type" "https://meta.linked.archi/archimate3/onto#Serving"
    And "leanix/acme/element/app-1" links to the relationship identified "r1" via "am:qualifiedServing"
    And every relationship is reachable from its source
