---
inclusion: always
---

# No personal or proprietary data

This repository is published: GitHub Pages, a public container image, and semantic assets other
graphs dereference. Everything in it — code, tests, fixtures, examples, documentation, CHANGELOG,
ADRs, `todo/` notes — is world-readable, and git history is published with it.

Real architecture models are the input to these converters, never content in them.

## Never commit

- **Real organisation names, product names or project names.** Not in fixtures, not in example
  IRIs, not in a CHANGELOG snippet pasted from a real run, not in an ADR illustrating a real
  case. This is the one that actually leaks, because a realistic example is easier to write than
  an invented one.
- **Real base IRIs or internal hostnames.** `https://archi.<company>/…` in a worked example is a
  leak even when the elements are renamed: the namespace names the organisation.
- **Real element, capability, application or process names** from a customer or employer model.
- **Real people** — names, email addresses, usernames, employee ids. Includes model authors,
  ADR authors, fact sheet subscribers, `metadata.annotations` owners and commit authors quoted
  in documentation.
- **Credentials of any kind.** API tokens, LeanIX technical-user secrets, GitLab PATs, deploy
  tokens, private keys, `.env` files, workspace API keys.
- **Real tenant or workspace identifiers.** A LeanIX workspace slug, a Structurizr workspace id,
  a Backstage catalog origin location.

## Use these placeholders

| For | Use |
|-----|-----|
| Domains | `example.org`, `example.com`, `example.net` (RFC 2606) or a `*.example.org` subdomain |
| Base IRIs | `https://example.org/la/`, `https://test.linked.archi/` in tests |
| Vendor tenants | `acme.` on the vendor's real domain — `https://acme.leanix.net/acme/` |
| **People** | **A role, not a name** — `Lead Architect`, `Security Officer`, `Product Owner` |
| Emails | The role: `owner@example.org`, `accountable@example.org`, `subscriber@example.org` |
| Organisations | `Acme`, or a domain-flavoured invention (`Sun Deals`, `Commerce Team`) |
| Teams | `team-payments`, `Platform Team` — a team is not a person |
| Internal codes | `APP-0001`, `CC-4711`, and an all-zero UUID `00000000-0000-4000-8000-000000000000` |
| Localhost | `127.0.0.1`, `localhost` |

### Never invent a person's name

Not even a plausible-sounding one. A fixture holding `"architect": "Jack Brown"` cannot be
distinguished, by a reader or by a scan, from one holding a real colleague's name — so the
convention has to be that **no value in a person slot ever looks like a person**. Use the role
that slot represents:

```json
"architect": "Lead Architect",
"techLead":  "Tech Lead",
"ism":       "Security Manager",
"product":   "Product Owner, Delivery Lead"
```

This reads no worse in a fixture, and it makes the check trivial: a two-word capitalised value in
an owner, author, architect, subscriber or stakeholder slot is a defect on sight.

The one exception is where the data model requires a human-shaped display name — a Backstage
`kind: User`, for instance. Use `Jane Doe` / `jane-doe@example.com`, the universally recognised
placeholder, and nothing else.

Third-party copyright names and licence notices must be retained as required by their upstream terms.

Public vendor documentation links are fine — `docs-eam.leanix.net`, `docs.structurizr.com`,
`backstage.io`. Linking a product's own docs is not a disclosure.

## Real models stay untracked

`playground/tst/` is gitignored and holds real models used for local verification. Keep it that
way. Never move a file out of it into a fixture, a doc example or a CHANGELOG snippet without
rewriting every name, IRI and address in it first. Converter output under `playground/*/out/`
inherits whatever was in its input.

## Check before committing

Run against staged content, not just the working tree:

Keep an org-specific denylist outside this file — a company name written here to make the check
concrete is itself the leak, and it would match on every run forever.

```bash
# 1. Your organisation's names and hosts. Keep the list in an untracked file.
#    printf 'acme-corp\nacme\\.internal\nwidgets\\.example\n' > .git/info/denylist
git grep -nI -iE -f .git/info/denylist -- .

# 2. Addresses that are not reserved-domain placeholders
git grep -hoIE '[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}' -- . \
  | grep -viE '@example\.(org|com|net)$' | sort -u

# 3. External hosts, to eyeball the list
git grep -hoIE 'https?://[a-zA-Z0-9.-]+' -- . | sed 's|https\?://||' | sort -u

# 4. Credential *values*, not the word "token" — matches secret shapes and literal assignments
git grep -nIE 'glpat-[A-Za-z0-9_-]{20}|ghp_[A-Za-z0-9]{36}|AKIA[0-9A-Z]{16}|BEGIN [A-Z ]*PRIVATE KEY' -- .
git grep -nIE '(password|secret|api[_-]?key|apiToken)[[:space:]]*[:=][[:space:]]*"[^"$<{.][^"]{7,}"' -- .

# 5. Person-slots whose value is not a role word — catches a half-masked fixture
git grep -nIE '(architect|techLead|tech-lead|ism|iso|contact|maintainer|Business Owner)"?[[:space:]]*[:=][[:space:]]*"?[A-Z][a-z]+ [A-Z][a-z]+' -- . \
  | grep -vE '(Architect|Lead|Owner|Manager|Officer|Team|Role|Engineer|Analyst|Doe|Unassigned)'

# 6. Two names in one value, which check 5's single-pair pattern misses
git grep -hoIE '"[A-Z][a-z]{2,12} [A-Z][a-z]{2,14}, ?[A-Z][a-z]{2,12} [A-Z][a-z]{2,14}"' -- . \
  | grep -vE '(Architect|Lead|Owner|Manager|Officer|Team|Role|Engineer|Analyst)'
```

Check 5 is an **allowlist**, not a name detector. Trying to detect person names by shape flags
every legitimate `Payments Team` and `Order Management`, which is 50 lines of noise and gets
ignored. Asserting instead that a person-slot contains a role word inverts it: the check is
silent on this repo and fires on the first real name reintroduced. `displayName` is deliberately
excluded — in Backstage and LeanIX it names teams, applications and capabilities far more often
than people.

Checks 5 and 6 exist because a half-masked fixture got through this file's first version. The
URLs had been rewritten to `example.org`, but seven people's names, an internal application id, a
cost centre code and a property **key** naming the company were all still there. Rewriting values
and leaving keys alone is the characteristic failure — check key names too.

Check 4 deliberately does not grep for `token`, `secret` or `bearer` as words. This codebase
discusses all three constantly — LeanIX authentication, GitLab deploy tokens, status *tokens* in
the vocabulary sense — so a word-based check returns a dozen false positives and gets ignored,
which is worse than no check.

Fixtures are the highest-risk files, because they are the ones most often produced by exporting
something real and trimming it. A fixture should read as obviously invented.

## If something already leaked

**A working-tree fix is not enough — the data stays in history, and history is pushed.** Report
it rather than quietly sanitising the current files, because a clean `HEAD` over a dirty history
reads as fixed and is not.

State plainly: which strings, which files, how many commits, and whether the affected commits are
reachable from `origin`. Removing them needs history rewriting (`git filter-repo`) plus a
force-push and re-clones by everyone using the repo — a destructive, coordinated operation that
is the owner's decision, never one to take unilaterally. If the repository was ever public,
treat the exposure as already occurred and say so.

```bash
# Scope the exposure: which commits, and are they pushed?
for c in $(git rev-list --all); do
  git grep -qI -iE -f .git/info/denylist $c -- 2>/dev/null \
    && echo "$c $(git log -1 --format='%ad %s' --date=short $c)"
done

git branch -r --contains <earliest-affected-commit>
```

A working-tree grep answers "is it clean now". Only the loop above answers "was it ever
committed", and that is the question that matters for anything already pushed.
