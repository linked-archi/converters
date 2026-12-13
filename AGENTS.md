# Working on the converters

Besides the code, this repository holds the published documentation in `docs/`, with the
architecture decision records in `docs/architecture/decisions/`; the executable specification in
`spec/` (Gherkin features run against the CLIs); `README.md` and `CHANGELOG.md`. Don't add `todo/`,
`.kiro/`, `.agents/`, plan or proposal files.

## No personal or proprietary data

Everything here is world-readable, and so is its Git history:

- Never commit real organisation, product or project names, real element names from a customer or
  employer model, real base IRIs or internal hostnames, real people, tenant or workspace
  identifiers, or credentials of any kind.
- Use `example.org`, `https://example.org/la/`, `Acme` and `acme.` on a vendor's domain. In a
  person's slot put a role (`Lead Architect`), never a person's name, not even an invented one.
- Real models used for local verification stay in the ignored `playground/tst/`.
- If something leaked, report it: a fix in the working tree leaves it in the history.
