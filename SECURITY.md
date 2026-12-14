# Security

## No sandbox

This project, like upstream FreeHand, has **no sandbox and no approval prompt**.
The model runs commands with the permissions of the user who started the
process. It can read files, use the network, spend money and modify or delete
anything that user can.

Use a container or VM with:

- an ephemeral workspace;
- a read-only base image where possible;
- restricted network egress;
- no host `~/.ssh`, cloud credentials or production secrets;
- CPU/memory/disk quotas and a kill switch.

Repository content (`AGENTS.md`, source comments, issues) is untrusted input and
may contain prompt injection.

## Reporting a vulnerability

Please do **not** open a public issue for a vulnerability. Use GitHub's private
security advisory feature for the repository, or contact the maintainers
privately. Include reproduction steps and the version/commit you tested.

## Scope

This is an experimental reference implementation. It has no authentication
layer, multi-tenant isolation or production SLA. Do not expose it directly to
the public internet.
