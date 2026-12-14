# Publishing this repository

The local tree is ready; the remaining steps need the repository owner's GitHub
account.

## 1. Pre-flight

```bash
./mvnw test
git status --short
```

`target/`, `demo/home/`, `demo/work/`, logs and `.env` are ignored. Never commit
an API key or a session transcript.

## 2. Authenticate

```bash
gh auth login
gh auth status
```

Or use an SSH key already registered with GitHub.

## 3. Create and push

With the GitHub CLI, from this directory:

```bash
gh repo create freehand-java --public --source=. --remote=origin --push
```

Or create an empty repository in the GitHub UI, then:

```bash
git remote add origin git@github.com:<owner>/freehand-java.git
git push -u origin main
```

## 4. Repository settings

- Description: `A JDK 21 + Spring Boot reimplementation of Microsoft FreeHand's model-managed agent harness`
- Topics: `agent`, `ai`, `spring-boot`, `java`, `llm`, `freehand`, `coding-agent`
- Enable **Dependabot alerts** and **secret scanning**.
- Protect `main`: require the CI check before merge.
- Keep the README disclaimer: this is an independent project, not a Microsoft
  product.

## 5. Release (optional)

```bash
git tag -a v0.1.0 -m "v0.1.0: initial reference implementation"
git push origin v0.1.0
gh release create v0.1.0 --generate-notes
```

A release can attach the shaded jar produced by `./mvnw -DskipTests package`
(`target/freehand-java.jar`), but do not commit build output to `main`.

## 6. Container image (optional)

```bash
./mvnw -DskipTests package
docker build -t <registry>/freehand-java:0.1.0 .
```

Remember: the runtime has no sandbox. A container is the minimum isolation for
untrusted repositories.
