# Contributing to Gym App

Thanks for your interest in contributing to **Gym App**! To keep the project healthy and to protect its dual-licensing model, please follow these guidelines.

## 1. Workflow (Pull Requests)

1. **Fork** this repository.
2. Create a branch for your feature or fix:
   ```bash
   git checkout -b feat/feature-name
   ```
3. Follow **Conventional Commits** (`feat:`, `fix:`, `docs:`, `refactor:`, `test:`, `chore:`).
4. Make sure the affected parts build and their tests pass (backend `./gradlew test`, web `npm test`, Android `./gradlew testDebugUnitTest`).
5. Keep code, comments and default UI strings in English, and add the Spanish and Brazilian Portuguese translations.
6. Never commit `.env` files, `local.properties`, keystores, API keys or any other secret.
7. Open a **Pull Request** describing what changed and how you tested it.

## 2. Contributor License Agreement (CLA)

By submitting any contribution (code, documentation, fixes or suggestions) to this repository through Pull Requests, Issues or any other means, you agree to the following terms:

1. **Grant of rights:** You grant the project maintainer (**SumaqBrDev / StratAi Consulting**) a perpetual, worldwide, non-exclusive, irrevocable, royalty-free license to use, reproduce, modify, distribute and **sublicense** your contributions under both the **GNU AGPL v3.0** and **proprietary Commercial Licenses**.
2. **Original work:** You state that the contribution is your original work and that you have the legal right to grant this license.
3. **No obligation to merge:** The maintainer may accept, modify or reject any contribution.

*This agreement keeps the project free for the community while it is funded through commercial licensing.*
