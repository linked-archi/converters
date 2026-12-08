@provenance
Feature: A fact says which input it came from

  A model built from several files used to hold every lifted fact in one semantic graph. Where two
  files contribute to one resource that resource carries two `prov:wasDerivedFrom` values and nothing
  pairs a value with a file — so "which input said *this*" had no answer.

  It has one now. Each input's facts go in a graph named after that input, and each graph is described
  in provenance as a `prov:Bundle` derived from the input it holds. "Everything this file produced" is
  then one `GRAPH` clause, and a fact two files both assert is attributable to each of them.

  Three kinds of content are separated by where they came from:

  - **lifted** facts, in `graph/semantic/{repo}/{path}` — one graph per input
  - what the **index** declares, in the graph named after the index, which is an input too
  - the **curated** model — the `arch:Model`, its folders and their ordering — in `graph/model`,
    derived from the index and from no descriptor

  A model built from one file keeps the bare `graph/semantic`. Partitioning one input would name a
  graph after the only file there is. There is no flag: the rule follows from the inputs.

  Only `backstage2linkedarchi` partitions today. See ADR 0008.

  Background:
    Given a file "checkout.yaml" containing:
      """
      apiVersion: backstage.io/v1alpha1
      kind: Component
      metadata:
        name: checkout
        title: Checkout Service
      spec:
        type: service
        dependsOn:
          - component:default/payments
      """
    And a file "payments.yaml" containing:
      """
      apiVersion: backstage.io/v1alpha1
      kind: Component
      metadata:
        name: payments
        title: Payments Service
      spec:
        type: service
        dependencyOf:
          - component:default/checkout
      """
    And a file "index.yaml" containing:
      """
      model:
        id: service-catalog
        architectureState: baseline
      views:
        - id: checkout
          file: checkout.yaml
        - id: payments
          file: payments.yaml
      """

  Scenario: Each input's facts land in a graph named after that input
    An element is a subject in its own descriptor's graph, and in another input's graph only where
    that input asserted something with the element as subject. `payments.yaml` declares
    `dependencyOf: component:default/checkout`, and the qualified predicate pointing from an element
    to a relationship takes the edge's *source* as its subject — so `checkout` is a subject in
    `payments-yaml` too, for the same reason the relationship resource is: `payments.yaml` did assert
    that edge. Placing it in `checkout-yaml` instead would put a triple in that graph which
    `checkout.yaml` never stated.
    `payments` gains nothing, being the edge's target and so only ever an object.
    When I convert "checkout.yaml payments.yaml" with the index "index.yaml"
    Then the run succeeds
    And "backstage/service-catalog/element/component/default/checkout" is stated in the graphs:
      | backstage/service-catalog/graph/semantic/checkout-yaml |
      | backstage/service-catalog/graph/semantic/payments-yaml |
      | backstage/service-catalog/graph/model                  |
    And "backstage/service-catalog/element/component/default/payments" is stated in the graphs:
      | backstage/service-catalog/graph/semantic/payments-yaml |
      | backstage/service-catalog/graph/model                  |

  Scenario: The unpartitioned graph is not also written
    Leaving it there would put the same facts in two places and let them disagree.

    When I convert "checkout.yaml payments.yaml" with the index "index.yaml"
    Then the run succeeds
    And the named graphs do not include "backstage/service-catalog/graph/semantic"

  Scenario: Each graph says which input it was lifted from
    This is the statement that makes the partition usable: without it a consumer would have to parse
    the graph IRI, which ADR 0008 §3 says not to do.

    When I convert "checkout.yaml payments.yaml" with the index "index.yaml"
    Then the run succeeds
    And the graph "backstage/service-catalog/graph/semantic/checkout-yaml" was lifted from:
      | checkout.yaml |
    And the graph "backstage/service-catalog/graph/semantic/payments-yaml" was lifted from:
      | payments.yaml |

  Scenario: A fact two inputs both assert is attributable to each of them
    Both descriptors declare the same edge — one as `dependsOn`, the other as `dependencyOf` — so it
    is one relationship resource, written into both graphs. This is the case a per-model graph cannot
    express at all: there the edge is one triple and the pairing with a file is lost.

    When I convert "checkout.yaml payments.yaml" with the index "index.yaml"
    Then the run succeeds
    And the relationship noted "dependsOn--component-default-checkout--component-default-payments" is stated in the graphs:
      | backstage/service-catalog/graph/semantic/checkout-yaml |
      | backstage/service-catalog/graph/semantic/payments-yaml |
      | backstage/service-catalog/graph/model                  |

  Scenario: The curated model is derived from the index, not from any descriptor
    The `arch:Model`, its folders and their ordering come from the index and the converter's own
    layout. Nearly half a model's triples used to sit in the semantic graph attributable to nothing.

    When I convert "checkout.yaml payments.yaml" with the index "index.yaml"
    Then the run succeeds
    And the graph "backstage/service-catalog/graph/model" was lifted from:
      | index.yaml |

  Scenario: What the index declares lands in the graph named after the index
    `architectureState` is declared in the index, so the index is the input it was lifted from. It is
    not curation — it says which reality the model describes — so it does not belong in `graph/model`.

    When I convert "checkout.yaml payments.yaml" with the index "index.yaml"
    Then the run succeeds
    And "backstage/service-catalog/model" links to "arch:Baseline" via "arch:architectureState"
    And the graph "backstage/service-catalog/graph/semantic/index-yaml" was lifted from:
      | index.yaml |

  Scenario: A model built from one file keeps the bare semantic graph
    Nothing to partition by, and a name derived from the only input would be noise every query has to
    carry.

    Given a file "solo.yaml" containing:
      """
      apiVersion: backstage.io/v1alpha1
      kind: Component
      metadata:
        name: checkout
      spec:
        type: service
      """
    When I convert "solo.yaml" with "--model-id solo"
    Then the run succeeds
    And the named graphs include "backstage/solo/graph/semantic"
    And "backstage/solo/element/component/default/checkout" is stated in the graphs:
      | backstage/solo/graph/semantic |
      | backstage/solo/graph/model    |

  Scenario: Every concept says which model it belongs to, from inside its own graph
    The partition is only usable if the pieces reassemble, and `arch:inModel` is what does it. It
    travels in the graph the concept is in, so no graph depends on another to be understood.

    When I convert "checkout.yaml payments.yaml" with the index "index.yaml"
    Then the run succeeds
    And "backstage/service-catalog/element/component/default/checkout" links to "backstage/service-catalog/model" via "https://meta.linked.archi/core#inModel"
    And "backstage/service-catalog/element/component/default/payments" links to "backstage/service-catalog/model" via "https://meta.linked.archi/core#inModel"
