# Releasing

Releases go to Maven Central as `io.github.ashishlohia70:sql-flex-query`. Pushing a tag such as `v1.0.0` runs [`.github/workflows/release.yml`](.github/workflows/release.yml), which:

1. checks that the tag matches the pom version,
2. runs the tests,
3. builds the jar, sources jar and javadoc jar,
4. signs them,
5. uploads them to the Central Portal,
6. creates a GitHub release.

The deployment then waits in the portal until you press **Publish**. Nothing is public on Central before that.

A published version can never be changed or deleted, so check the deployment before you press Publish.

## One-time setup

### 1. Central Portal namespace and token

1. Sign in at <https://central.sonatype.com> with the `ashishlohia70` GitHub account. The `io.github.ashishlohia70` namespace is verified automatically. Check it under **Namespaces**.
2. Open **Account**, then **Generate User Token**. Keep the username and password it shows for step 3.

### 2. Signing key

Central needs every file signed with a key whose public half is on a public keyserver.

```bash
gpg --quick-gen-key "Ashish Lohia" rsa4096 sign 3y     # asks for a passphrase
gpg --list-secret-keys --keyid-format long             # note the key id after "rsa4096/"
gpg --keyserver hkps://keyserver.ubuntu.com --send-keys KEYID
gpg --armor --export-secret-keys KEYID > private-key.asc
```

- The user id (`"Ashish Lohia"`) is public on the keyserver. Add an email address only if you want it published.
- If `--send-keys` can't get through a proxy, paste the output of `gpg --armor --export KEYID` into <https://keyserver.ubuntu.com/#submitKey>.
- Keep a backup of the key and its revocation certificate (gpg prints where it stored it) somewhere safe. Use the same key for later releases.

### 3. GitHub secrets

In the repository, open **Settings → Secrets and variables → Actions** and add four repository secrets:

| Secret | Value |
| --- | --- |
| `CENTRAL_TOKEN_USERNAME` | the token username from step 1 |
| `CENTRAL_TOKEN_PASSWORD` | the token password from step 1 |
| `GPG_PRIVATE_KEY` | the whole contents of `private-key.asc`, including the `BEGIN`/`END` lines |
| `GPG_PASSPHRASE` | the key's passphrase |

Then delete `private-key.asc`.

## Each release

1. Set the version in `pom.xml` (for example `1.1.0`, with no `-SNAPSHOT`), and change the version in the README's Installation section to match. Commit, push `main`, and wait for CI to pass.
2. Tag the commit and push the tag:

   ```bash
   git tag -a v1.1.0 -m "v1.1.0"
   git push origin v1.1.0
   ```

3. Watch the **Release** workflow in the Actions tab. When it finishes, open <https://central.sonatype.com/publishing/deployments>, check the files, and press **Publish**. The version reaches Maven Central within about 30 minutes; search results can take longer.
4. Optionally set `pom.xml` to the next `-SNAPSHOT` version for further development. Keep the released version in the README.

To check the release build locally without a key: `mvn verify -Prelease -Dgpg.skip`.

## If something goes wrong

- **The workflow fails before uploading**, for example on a test failure, a version mismatch or a missing secret: fix the problem, then move the tag:

  ```bash
  git tag -d v1.1.0
  git push --delete origin v1.1.0
  ```

  Tag the fixed commit and push the tag again.
- **The upload fails validation, or you spot a problem in the portal before publishing:** press **Drop** on the deployment. Then delete the tag as above, delete the GitHub release, fix the problem and tag again.
- **After Publish:** the version is permanent. Fix the problem and release a new version.
