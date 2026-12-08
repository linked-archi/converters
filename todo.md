# Publication and maintenance

The public source repository is [linked-archi/converters](https://github.com/linked-archi/converters).
The first GitHub release is 1.3.0. GitHub history starts from a reviewed source
snapshot; legacy GitLab history and its v1.2.0 tag are retained separately.

## Release verification

- [x] Package all eight tools in TAR, ZIP and the runtime image.
- [x] Include project licensing and third-party notices.
- [x] Run Java 25 tests, distribution smoke checks, workflow lint and a snapshot secret scan.
- [x] Validate the documentation with GitHub source and Pages URLs.
- [ ] Verify the first GitHub main and release-tag workflows.
- [ ] Verify anonymous release downloads, Pages and GHCR pulls by digest.
- [ ] Migrate downstream consumers to the verified digest and URLs before retiring legacy publishing.

## Ongoing maintenance

- Refresh the runtime dependency inventory and notices when dependencies change.
- Protect release tags and use a new version for corrections.
- Keep real customer/employer input models outside Git and Docker build contexts.
- Retain the custom GitLab registry example for self-hosted consumers.
