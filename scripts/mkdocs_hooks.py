"""MkDocs build hooks.

Currently one job: inline `CHANGELOG.md` into `docs/changelog.md` with its links rewritten so they
work on the docs site as well as in the repository.

## The problem

`CHANGELOG.md` lives at the repository root and is the single source of truth for release notes. Its
links are written relative to that location — `docs/architecture/serialization.md` — which is correct
when the file is read on GitLab.

MkDocs serves the same content as a page at the *docs* root, so it resolves those links relative to
`docs/`, looks for `docs/docs/architecture/…`, finds nothing, and leaves the href unrewritten. The
published page then carries `href="docs/architecture/serialization.md"`, which a reader resolves
against `/changelog/` and gets a 404. Twenty-eight links were dead this way, and `--strict` reported
every one of them.

Links to `todo/` fail differently and for a reason no prefix fix can solve: those files are not part
of the site at all, so there is no page to land on.

## Why a hook rather than editing the links

Every alternative makes one of the two audiences wrong:

- Rewriting the links to be docs-root-relative breaks them for anyone reading `CHANGELOG.md` in the
  repository, which is where a released tag is read from.
- Making them absolute GitLab URLs works everywhere but sends a site reader out of the site for
  content the site already has, and buries a long URL in every entry.

A build-time rewrite keeps the source file idiomatic for its own location and produces correct links
for the other one. The source of truth stays a single file.

## Why it inlines rather than post-processing

`pymdownx.snippets` expands `--8<--` during markdown *conversion*, which happens after
`on_page_markdown`. So a hook at that stage sees only the directive, never the changelog body. The
alternative — rewriting hrefs in `on_page_content`, after conversion — runs too late for MkDocs' own
link validation, so `--strict` would keep failing on links that are in fact fine.

Expanding the snippet here instead puts the rewritten links in front of the validator, which is what
makes `--strict` meaningful rather than something to be suppressed.
"""

from __future__ import annotations

import re
from pathlib import Path
from urllib.parse import urlsplit

#: The page that inlines the changelog, and the file it inlines.
CHANGELOG_PAGE = "changelog.md"

#: `--8<-- "CHANGELOG.md"`, with the quoting and spacing pymdownx.snippets accepts.
SNIPPET = re.compile(r'^\s*(?:-{2,}8<-{2,})\s+"(?P<path>[^"]+)"\s*$', re.M)

#: A markdown link whose target is a repository-root-relative path we have to fix.
#: Group `root` is the leading directory, which decides how it is fixed.
LINK = re.compile(r"\]\((?P<target>(?P<root>docs|todo)/[^)\s]+)\)")

#: A link to `todo/` from a page anywhere in the docs tree, however many `../` it climbs.
#: `docs/architecture/decisions/0006-….md` reaches the working notes as `../../../todo/…`, which is
#: right in the repository and meaningless on the site.
TODO_LINK = re.compile(r"\]\((?:\.\./)+(?P<target>todo/[^)\s]+)\)")


def _repository_file(repo_url: str, target: str) -> str:
    blob = "blob" if urlsplit(repo_url).hostname == "github.com" else "-/blob"
    return f"{repo_url.rstrip('/')}/{blob}/main/{target}"


def _rewrite_links(markdown: str, repo_url: str) -> str:
    """Repoint root-relative links so they resolve from a page at the docs root.

    `docs/…` loses the prefix: the page sits at the docs root, so `architecture/serialization.md`
    is what MkDocs needs, and it validates and rewrites that to the served URL itself.

    `todo/…` becomes an absolute repository URL. Those files are deliberately not published — they
    are working notes and upstream requests — so there is nothing on the site to point at, and a
    reader following one wants the file in the repository anyway.
    """

    def replace(match: re.Match[str]) -> str:
        target, root = match.group("target"), match.group("root")
        if root == "docs":
            return f"]({target[len('docs/'):]})"
        return f"]({_repository_file(repo_url, target)})"

    return LINK.sub(replace, markdown)


def _absolutise_todo_links(markdown: str, repo_url: str) -> str:
    """Point `../../../todo/…` at the repository.

    `todo/` holds working notes and upstream requests and is deliberately not published, so no amount
    of relative-path arithmetic can make such a link resolve on the site — there is no page to land
    on. An absolute repository URL is the only target that works from both places.

    Applied to every page, not just the changelog: the constraint is a property of `todo/` rather
    than of any one page, and this is the rule that stops the next ADR reintroducing it.
    """
    base = repo_url.rstrip("/")
    if not base:
        return markdown
    return TODO_LINK.sub(lambda m: f"]({_repository_file(base, m.group('target'))})", markdown)


def on_page_markdown(markdown: str, page, config, files) -> str:  # noqa: ANN001, ARG001
    """Rewrite links that cannot be relative, and expand the changelog snippet.

    Ordinary `docs/` pages are otherwise left alone: their links are already relative to their own
    location, so they need no help and rewriting them would break them.
    """
    repo_url = config.get("repo_url") or ""
    markdown = _absolutise_todo_links(markdown, repo_url)

    if page.file.src_uri != CHANGELOG_PAGE:
        return markdown

    project_root = Path(config["config_file_path"]).parent

    def expand(match: re.Match[str]) -> str:
        source = project_root / match.group("path")
        if not source.is_file():
            # Leave the directive in place rather than silently emitting nothing: pymdownx.snippets
            # has `check_paths: true`, so it will fail the build and name the missing file, which is
            # a better outcome than a changelog page that is quietly empty.
            return match.group(0)
        return _rewrite_links(source.read_text(encoding="utf-8"), repo_url)

    return SNIPPET.sub(expand, markdown)
