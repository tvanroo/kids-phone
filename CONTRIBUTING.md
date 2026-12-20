# Contributing

Work from a clean checkout and use synthetic data. Configure your own GitHub noreply identity locally before committing. Review the hooks and enable them for this clone.

```sh
git config --local core.hooksPath .githooks
git diff --cached --check
python3 scripts/public_check.py
```

The check reads the Git index. Stage only reviewed files. Blocked item numbers correspond to the one-based order of Git index entries or the relevant commit tree. Do not paste raw output containing private paths or content into issues. If the pre-push check finds a problem in an earlier commit, a later cleanup commit alone will still fail.

Describe the behavior changed and tests performed, including Android version and installation mode. Use test identities only. Keep personal support cases, live device policies, real SMS and location history out of the project.
