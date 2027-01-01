# Repository instructions

## Testing and public documentation

- Commit meaningful fixes and their automated tests. Keep detailed QA reports, raw logs, traces, screenshots, recordings, and other test evidence under the ignored `qa-private/` directory or outside the repository. Do not force-add these files.
- Keep `TESTING.md` limited to reusable commands, project-level coverage, and verified milestone results. Do not update it after routine changes or individual debugging sessions.
- Use placeholders in public examples for device names, ADB serials, host addresses, usernames, and machine-specific paths. Use isolated databases and fictional demo accounts in tests.
- Before committing, review the staged diff and commit message for personal device details (including partial identifiers), local paths, screenshots or traces, credentials, and other private information. Use a GitHub-provided noreply address for public commit attribution rather than a personal mailbox.
- Keep private history backups and raw QA evidence out of public remotes.
