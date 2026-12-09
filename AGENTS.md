# Working on the converters

This repository is public, and its working notes are not kept in it. Specifications, task notes,
steering and agent memory for the converters are in the private `linked-archi/specs` repository,
checked out as `_specs/` at the root of the Linked.Archi workspace.

Read there before a change:

| Path in `_specs/` | Holds |
|---|---|
| `AGENTS.md` | how the specs repository is laid out and used, by every agent |
| `converters/README.md` | the index of this repository's notes |
| `converters/steering/no-sensitive-data.md` | the full rule on personal and proprietary data, the placeholders, the checks before a commit |
| `converters/tasks/<name>/` | work in progress and finished, with decisions and what is left |
| `converters/memory/` | facts and decisions agents keep about this repository |

Write new notes there too. Don't add `todo/`, `.kiro/`, `.agents/`, plan or proposal files here.

What this repository holds besides the code: the published documentation in `docs/`, with the
architecture decision records in `docs/architecture/decisions/`; the executable specification in
`spec/` (Gherkin features run against the CLIs); `README.md` and `CHANGELOG.md`.

## No personal or proprietary data

Everything here is world-readable, and so is its Git history. This holds with or without the specs
repository at hand:

- Never commit real organisation, product or project names, real element names from a customer or
  employer model, real base IRIs or internal hostnames, real people, tenant or workspace
  identifiers, or credentials of any kind.
- Use `example.org`, `https://example.org/la/`, `Acme` and `acme.` on a vendor's domain. In a
  person's slot put a role (`Lead Architect`), never a person's name, not even an invented one.
- Real models used for local verification stay in the ignored `playground/tst/`.
- If something leaked, report it: a fix in the working tree leaves it in the history.
