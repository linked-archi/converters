@iri-layout
Feature: Every IRI a run mints follows the Linked.Archi layout
  A converted model is named as every Linked.Archi tool names a model (DD-41,
  https://meta.linked.archi/docs/guide/iri-minting/): the model namespace `{base}{notation}/{modelId}/`,
  which the model states; the model itself at `{ns}model`; `{ns}{kind}/{id}` for an element, a
  relationship, a view or a folder; and a node or a link in its view's IRI, `{view}#node-{id}` or
  `{view}#link-{id}`, so that a shape's IRI pasted in a browser opens its view's page and scrolls to it.

  Background:
    Given a file "order-flow.puml" containing:
      """
      @startuml
      title Order Flow
      class OrderService
      class PaymentService
      OrderService --> PaymentService : authorises
      @enduml
      """
    And a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: order-flow
          file: order-flow.puml
      """

  Scenario: The model states its namespace
    A reader finds the model a resource is in by this namespace, never by taking the IRI apart.

    When I convert "order-flow.puml" with the index "index.yaml"
    Then the run succeeds
    And the model "plantuml/order-domain/model" exists
    And "plantuml/order-domain/model" has "vann:preferredNamespaceUri" "https://example.org/la/plantuml/order-domain/"
    And "plantuml/order-domain/model" has "vann:preferredNamespacePrefix" "m"

  Scenario: The model's IRI from before the layout still reaches it
    Until the layout the model was `{base}{notation}/{modelId}`, and graphs, links and commits hold that
    IRI. Every run says it is replaced, as for a model whose id changes (ADR 0003).

    When I convert "order-flow.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain" links to "plantuml/order-domain/model" via "owl:sameAs"
    And "plantuml/order-domain" links to "plantuml/order-domain/model" via "dct:isReplacedBy"
    And "plantuml/order-domain/model" links to "plantuml/order-domain" via "dct:replaces"

  Scenario: A node is named in its view, after the element it shows
    When I convert "order-flow.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/order-flow#node-OrderService" links to "plantuml/order-domain/view/order-flow" via "archvis:view"
    And "plantuml/order-domain/view/order-flow#node-OrderService" links to "plantuml/order-domain/element/OrderService" via "archvis:archElement"
    And no IRI in the graph contains "/view/order-flow/node/"
    And no IRI in the graph contains "/view/order-flow/link/"

  Scenario: The root folder has a name of its own
    `{ns}folder` would be a prefix of every other folder's IRI, so a reader finding a resource's owner
    as the nearest enclosing resource would take each folder for a part of the root.

    When I convert "order-flow.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/folder/am-root" has "rdf:type" "https://meta.linked.archi/core#Folder"
    And "plantuml/order-domain/folder/Elements" links to "plantuml/order-domain/folder/am-root" via "dct:isPartOf"
    And "plantuml/order-domain/folder/Views" links to "plantuml/order-domain/folder/am-root" via "dct:isPartOf"
    And "plantuml/order-domain/folder" is not in the graph
