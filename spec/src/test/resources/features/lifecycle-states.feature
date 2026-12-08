@lifecycle
Feature: A diagram index declares where each diagram is in its lifecycle

  `status:` says what a diagram is, not whether it exists. Every state is converted, and carries
  an `adms:status` that reports where it stands. A consumer that wants only current diagrams
  filters on that in the triplestore.

  This is the safer default in both directions. A diagram that has been released cannot simply
  vanish when it falls out of favour, because documentation, other models and downstream graphs
  already link to its IRIs — so `deprecated` and `archived` stay and say what they are. And a
  diagram nobody has released yet is still worth having in a graph that reviewers and tooling can
  read, marked plainly as unfinished.

  Withholding a diagram is a publishing decision, so it is asked for: `--exclude-states`. Leaving
  one out is what breaks links, and a build that does it should say so out loud rather than have it
  happen by default.

  The status is published with `adms:status` from ADMS, whose concepts come from
  http://purl.org/adms/status/, so a consumer that reads DCAT-AP understands the lifecycle
  without knowing anything about Linked.Archi.

  Background:
    Given a file "current.puml" containing:
      """
      @startuml
      class OrderService
      @enduml
      """
    And a file "leaving.puml" containing:
      """
      @startuml
      class LegacyOrderService
      @enduml
      """

  Scenario: A published diagram says so in the graph
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
      """
    When I convert "current.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/current" has "adms:status" "http://purl.org/adms/status/Completed"

  Scenario: A deprecated diagram stays resolvable and is marked as deprecated
    Removing it would break every inbound link, which is the opposite of what deprecating
    something is for. It stays in the graph and says what it is.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
        - id: leaving
          file: leaving.puml
          status: deprecated
      """
    When I convert "current.puml leaving.puml" with the index "index.yaml"
    Then the run succeeds
    And the views are:
      | plantuml/order-domain/view/current |
      | plantuml/order-domain/view/leaving |
    And "plantuml/order-domain/view/leaving" has "adms:status" "http://purl.org/adms/status/Deprecated"

  Scenario: An archived diagram is kept for the record
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: leaving
          file: leaving.puml
          status: archived
      """
    When I convert "leaving.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/leaving" has "adms:status" "http://purl.org/adms/status/Withdrawn"

  Scenario Outline: A diagram that was never released is converted, and marked as unfinished
    It is in the graph so reviewers and tooling can read it, and `adms:status` says plainly that
    nobody has released it. Nothing about it is presented as current.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
        - id: unreleased
          file: leaving.puml
          status: <status>
      """
    When I convert "current.puml leaving.puml" with the index "index.yaml"
    Then the run succeeds
    And the views are:
      | plantuml/order-domain/view/current    |
      | plantuml/order-domain/view/unreleased |
    And "plantuml/order-domain/view/unreleased" has "adms:status" "http://purl.org/adms/status/UnderDevelopment"

    Examples:
      | status    |
      | draft     |
      | in-review |

  Scenario Outline: --exclude-states withholds a state for a build that must not publish it
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
        - id: unreleased
          file: leaving.puml
          status: <status>
      """
    When I convert "current.puml leaving.puml" with the index "index.yaml" and "--exclude-states <status>"
    Then the run succeeds
    And the views are:
      | plantuml/order-domain/view/current |

    Examples:
      | status    |
      | draft     |
      | in-review |

  Scenario: --exclude-states leaves out only what it names
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: draft
        - id: unreleased
          file: leaving.puml
          status: in-review
      """
    When I convert "current.puml leaving.puml" with the index "index.yaml" and "--exclude-states in-review"
    Then the run succeeds
    And the views are:
      | plantuml/order-domain/view/current |

  Scenario: --exclude-states cannot empty the run
    A build that converts nothing writes an empty graph and exits zero, which looks like success.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
      """
    When I convert "current.puml" with the index "index.yaml" and "--exclude-states draft,in-review,publish,deprecated,archived"
    Then the run fails with exit code 2
    And the output mentions "names every state"
    And nothing is written

  Scenario: An unrecognised --exclude-states value fails the run
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
      """
    When I convert "current.puml" with the index "index.yaml" and "--exclude-states publsih"
    Then the run fails with exit code 2
    And the output mentions "Unknown status 'publsih'"
    And the output mentions "--exclude-states"
    And nothing is written

  Scenario: --include-states is accepted, ignored, and explained
    It only ever added to the processed set, and that set is now everything. Reinterpreting it as
    "only these" would quietly narrow the output of every pipeline that passes it, so it is ignored
    and the author is told why.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
        - id: unreleased
          file: leaving.puml
          status: draft
      """
    When I convert "current.puml leaving.puml" with the index "index.yaml" and "--include-states draft"
    Then the run succeeds
    And the output mentions "--include-states no longer changes anything"
    And the output mentions "--exclude-states"
    And the views are:
      | plantuml/order-domain/view/current    |
      | plantuml/order-domain/view/unreleased |

  Scenario: An entry that declares no status is published, and the graph claims nothing
    Silence is not an author saying the diagram is finished, so no `adms:status` is invented
    for it. It is still converted: publishing is the default.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
      """
    When I convert "current.puml" with the index "index.yaml"
    Then the run succeeds
    And the model "plantuml/order-domain/model" exists
    And "plantuml/order-domain/view/current" has no "adms:status"

  Scenario: A status on the model is the default for its views
    One line retires a whole model, without editing every view under it.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
        status: archived
      views:
        - id: current
          file: current.puml
        - id: leaving
          file: leaving.puml
          status: publish
      """
    When I convert "current.puml leaving.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/current" has "adms:status" "http://purl.org/adms/status/Withdrawn"
    And "plantuml/order-domain/view/leaving" has "adms:status" "http://purl.org/adms/status/Completed"

  Scenario Outline: An unrecognised status fails the run rather than publishing quietly
    Before statuses were checked, anything that was not exactly `draft` published. A typo in
    `draft`, or a state the converters had never heard of, published silently.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: "<status>"
      """
    When I convert "current.puml" with the index "index.yaml"
    Then the run fails with exit code 2
    And the output mentions "Unknown status '<status>'"
    And the output mentions "draft, in-review, publish, deprecated, archived"
    And nothing is written

    Examples:
      | status  |
      | publsih |
      | final   |
      | live    |
      | wip     |

  Scenario Outline: A draft is still a draft however it is capitalised
    `status: Draft` used to fall through to "publish", because the filter compared against the
    lowercase literal `draft`. It is read as a draft whatever its case, which is what decides the
    `adms:status` in the graph and whether `--exclude-states draft` catches it.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: "<status>"
      """
    When I convert "current.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/current" has "adms:status" "http://purl.org/adms/status/UnderDevelopment"

    Examples:
      | status |
      | Draft  |
      | DRAFT  |

  Scenario Outline: --exclude-states reads a state the same way status: does
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: draft
      """
    When I convert "current.puml" with the index "index.yaml" and "--exclude-states <spelling>"
    Then the run succeeds
    And the model "plantuml/order-domain/model" does not exist

    Examples:
      | spelling |
      | draft    |
      | Draft    |
      | DRAFT    |

  Scenario Outline: A synonym for a state is accepted rather than failing the run
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: "<status>"
      """
    When I convert "current.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/current" has "adms:status" "<concept>"

    Examples:
      | status    | concept                                |
      | published | http://purl.org/adms/status/Completed   |
      | obsolete  | http://purl.org/adms/status/Deprecated  |

  Scenario: render agrees with convert about which diagrams exist
    A published graph with no picture, or a picture with no graph, is a broken documentation
    page. Both commands read the same states from the same index.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
        - id: leaving
          file: leaving.puml
          status: deprecated
      """
    When I render "current.puml leaving.puml" with the index "index.yaml"
    Then the run succeeds
    And the rendered files are:
      | current.svg |
      | leaving.svg |

  Scenario: render draws an unreleased diagram too, so the graph is not missing a picture
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
        - id: unreleased
          file: leaving.puml
          status: draft
      """
    When I render "current.puml leaving.puml" with the index "index.yaml"
    Then the run succeeds
    And the rendered files are:
      | current.svg    |
      | unreleased.svg |

  Scenario: render and convert agree about an excluded state
    The two commands resolve the state set the same way, so excluding one from a render leaves no
    picture for a diagram the matching convert also leaves out of the graph.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
        - id: unreleased
          file: leaving.puml
          status: draft
      """
    When I render "current.puml leaving.puml" with the index "index.yaml" and "--exclude-states draft"
    Then the run succeeds
    And the rendered files are:
      | current.svg |

  Scenario: --include-drafts is accepted so existing pipelines keep running
    It asked for the one thing that now happens anyway, so the run does what it always did and
    says the flag is no longer needed.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: unreleased
          file: leaving.puml
          status: draft
      """
    When I convert "leaving.puml" with the index "index.yaml" and "--include-drafts"
    Then the run succeeds
    And the output mentions "--include-drafts no longer changes anything"
    And the views are:
      | plantuml/order-domain/view/unreleased |

  Scenario: A retired diagram says what to read instead
    A status says a diagram is on its way out. `supersededBy:` says where to go, which is the half
    of a deprecation a reader actually needs.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: leaving
          file: leaving.puml
          status: deprecated
          supersededBy: current
        - id: current
          file: current.puml
          status: publish
      """
    When I convert "leaving.puml current.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/leaving" has "dct:isReplacedBy" "https://example.org/la/plantuml/order-domain/view/current"
    And "plantuml/order-domain/view/current" has "dct:replaces" "https://example.org/la/plantuml/order-domain/view/leaving"

  Scenario: A successor is a different diagram, not the same one renamed
    `formerIds:` aliases one resource under a previous name and says `owl:sameAs`. A successor is a
    second diagram, so claiming the two are the same would merge their elements as well.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: leaving
          file: leaving.puml
          status: archived
          supersededBy: current
        - id: current
          file: current.puml
          status: publish
      """
    When I convert "leaving.puml current.puml" with the index "index.yaml"
    Then the run succeeds
    And "plantuml/order-domain/view/leaving" has no "owl:sameAs"

  Scenario Outline: A successor that cannot be followed is refused
    `dct:isReplacedBy` is there to be followed, so it has to arrive somewhere published.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: leaving
          file: leaving.puml
          status: <status>
          supersededBy: <successor>
        - id: current
          file: current.puml
          status: <successor status>
      """
    When I convert "leaving.puml current.puml" with the index "index.yaml"
    Then the run fails with exit code 2
    And the output mentions "<complaint>"
    And nothing is written

    Examples:
      | status     | successor | successor status | complaint                                |
      | deprecated | nowhere   | publish          | Unresolved supersededBy                  |
      | deprecated | leaving   | publish          | Self-referential supersededBy            |
      | publish    | current   | publish          | supersededBy on a current entry          |
      | deprecated | current   | draft            | points at an unpublished entry           |

  Scenario: An archived diagram is drawn by default, so its image URL keeps resolving
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
        - id: leaving
          file: leaving.puml
          status: archived
      """
    When I render "current.puml leaving.puml" with the index "index.yaml"
    Then the run succeeds
    And the rendered files are:
      | current.svg |
      | leaving.svg |

  Scenario: --no-render-archived leaves the archived picture out
    For an output directory that should hold only what is still in use. The tradeoff is that any
    URL already published for the archived image stops resolving, which is why it is opt-in.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
        - id: leaving
          file: leaving.puml
          status: archived
      """
    When I render "current.puml leaving.puml" with the index "index.yaml" and "--no-render-archived"
    Then the run succeeds
    And the rendered files are:
      | current.svg |

  Scenario: --no-render-archived does not touch the graph
    Only the picture is withheld. The diagram keeps its IRIs, so nothing that links to it breaks.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: leaving
          file: leaving.puml
          status: archived
      """
    When I convert "leaving.puml" with the index "index.yaml"
    Then the run succeeds
    And the views are:
      | plantuml/order-domain/view/leaving |

  Scenario: A published diagram cannot go back to being a draft
    Its IRIs are already public, and "unfinished" is not something a public resource can be.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
      """
    When I convert "current.puml" with the index "index.yaml"
    Then the run succeeds
    And "identity-lock.yaml" records the view "current" for "current.puml"
    When the index "index.yaml" is replaced with:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: draft
      """
    And I convert "current.puml" with the index "index.yaml"
    Then the run fails with exit code 2
    And the output mentions "'publish' cannot become 'draft'"
    And the output mentions "Send it to 'in-review' instead"

  Scenario: A published diagram can be sent back for validation
    This is the move that makes in-review more than a synonym for draft: it is the only state a
    live diagram can return to without being retired.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
      """
    When I convert "current.puml" with the index "index.yaml"
    Then the run succeeds
    When the index "index.yaml" is replaced with:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: in-review
      """
    And I convert "current.puml" with the index "index.yaml" and "--exclude-states in-review"
    Then the run succeeds
    And the output mentions "was published as 'publish'"
    And the output mentions "--exclude-states"

  Scenario: A draft cannot skip the validation in-review exists to require
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: draft
      """
    When I convert "current.puml" with the index "index.yaml"
    Then the run succeeds
    When the index "index.yaml" is replaced with:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
      """
    And I convert "current.puml" with the index "index.yaml"
    Then the run fails with exit code 2
    And the output mentions "validation 'in-review' exists to require"

  Scenario: --allow-state-change accepts a move the lifecycle refuses
    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: publish
      """
    When I convert "current.puml" with the index "index.yaml"
    Then the run succeeds
    When the index "index.yaml" is replaced with:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: draft
      """
    And I convert "current.puml" with the index "index.yaml" and "--allow-state-change"
    Then the run succeeds

  Scenario: An index adopting states for the first time is not held to a transition
    There is no recorded state to move from, so the first run records and the next one enforces.
    Adopting the mechanism needs no migration.

    Given a file "index.yaml" containing:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
      """
    When I convert "current.puml" with the index "index.yaml"
    Then the run succeeds
    When the index "index.yaml" is replaced with:
      """
      model:
        id: order-domain
      views:
        - id: current
          file: current.puml
          status: archived
      """
    And I convert "current.puml" with the index "index.yaml"
    Then the run succeeds
