import { defineConfig } from "orval";

// Generated code lives in src/shared/api/generated (gitignored) and is rebuilt from the
// contract by the predev/prebuild/pretest/pretypecheck npm hooks, so it can never drift.
export default defineConfig({
  gymApi: {
    input: { target: "../contracts/openapi/openapi.yaml" },
    output: {
      mode: "tags-split",
      target: "src/shared/api/generated/endpoints.ts",
      schemas: "src/shared/api/generated/model",
      client: "react-query",
      httpClient: "fetch",
      clean: true,
      override: {
        fetch: { includeHttpResponseReturnType: false },
        mutator: {
          path: "./src/shared/api/mutator.ts",
          name: "apiFetch",
        },
      },
    },
  },
});
