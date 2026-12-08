@plantuml @identity
Feature: A synthesised relationship id stays inside a filename

  PlantUML gives an arrow no identifier, so the converter composes one from the two endpoint ids and
  the label (ADR 0005). That is the right basis for identity — it is what makes a call and its reply
  two resources, and the same arrow drawn in two views one resource — but all three pieces are
  author-supplied text with no length limit.

  A path segment does have a limit. It becomes a filename wherever the graph is materialised as
  documents, one per resource, and 255 bytes is the ceiling on every mainstream filesystem. Beyond it
  the write fails, and because it fails at the last step it takes the whole publication down.

  This is reached by ordinary practice, not by pathological input: an author names a participant after
  the URL of its API contract and gives it no alias, so the URL is what the source refers to it by and
  therefore what its id is built from. Two of those plus a label ran to 644 bytes on a real corpus.
  Giving those participants a short alias is the other way to keep the address small, and it is worth
  doing — but an author who does not should still get a publishable graph.

  So the composed name is truncated and a digest of the whole of it is appended. The address fits, the
  identity is carried by the digest, and the composed name is published as skos:notation so nothing is
  lost.

  Scenario: A message between participants named by URL is still publishable
    The reported defect. Both participants are named by a URL to an API specification, which flattens
    into a very long id fragment; the composed name exceeds the limit and the address must not.

    Given a file "urls.puml" containing:
      """
      @startuml
      participant "https://git.example.org/group-one/spec-registry/alpha-api-contract/-/blob/main/specifications/openapi/v3/alpha-api-contract-openapi.yaml"
      participant "https://git.example.org/group-two/platform-services/beta-proxy/-/blob/develop/specifications/openapi/v3/beta-proxy-openapi-2.0.yml"
      "https://git.example.org/group-one/spec-registry/alpha-api-contract/-/blob/main/specifications/openapi/v3/alpha-api-contract-openapi.yaml" -> "https://git.example.org/group-two/platform-services/beta-proxy/-/blob/develop/specifications/openapi/v3/beta-proxy-openapi-2.0.yml": wait for confirmation
      @enduml
      """
    When I convert "urls.puml"
    Then the run succeeds
    And the relationship noted "https_git.example.org_group-one_spec-registry_alpha-api-contract_-_blob_main_specifications_openapi_v3_alpha-api-contract-openapi.yaml__https_git.example.org_group-two_platform-services_beta-proxy_-_blob_develop_specifications_openapi_v3_beta-proxy-openapi-2.0.yml__wait_for_confirmation" has an id within the filename limit

  Scenario: Two long messages that agree up to the truncation stay two resources
    What truncation on its own would break. These two compose to the same first 180 characters and
    differ only in the label at the end, so a scheme that merely cut the name short would merge them —
    trading an unwritable id for a silently wrong one. The digest is taken over the whole name.

    Given a file "twolong.puml" containing:
      """
      @startuml
      participant "https://git.example.org/group-one/spec-registry/alpha-api-contract/-/blob/main/specifications/openapi/v3/alpha-api-contract-openapi.yaml"
      participant "https://git.example.org/group-one/spec-registry/alpha-api-contract/-/blob/main/specifications/openapi/v3/alpha-api-contract-openapi.yml"
      "https://git.example.org/group-one/spec-registry/alpha-api-contract/-/blob/main/specifications/openapi/v3/alpha-api-contract-openapi.yaml" -> "https://git.example.org/group-one/spec-registry/alpha-api-contract/-/blob/main/specifications/openapi/v3/alpha-api-contract-openapi.yml": approve
      "https://git.example.org/group-one/spec-registry/alpha-api-contract/-/blob/main/specifications/openapi/v3/alpha-api-contract-openapi.yaml" -> "https://git.example.org/group-one/spec-registry/alpha-api-contract/-/blob/main/specifications/openapi/v3/alpha-api-contract-openapi.yml": reject
      @enduml
      """
    When I convert "twolong.puml"
    Then the run succeeds
    And there are exactly 2 relationships

  Scenario: The composed name is recoverable from the graph
    The id is lossy by design, so the way back has to be published. skos:notation is where it lives,
    and it names the endpoints and the label in full however long they were.

    Given a file "short.puml" containing:
      """
      @startuml
      participant ClientApp
      participant OrderService
      ClientApp -> OrderService: create order
      @enduml
      """
    When I convert "short.puml"
    Then the run succeeds
    And the relationship noted "ClientApp__OrderService__create_order" has "uml:messageSort" "https://meta.linked.archi/uml/onto#SynchCall"
    And the relationship noted "ClientApp__OrderService__create_order" has an id within the filename limit
