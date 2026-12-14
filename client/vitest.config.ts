import { defineConfig } from "vitest/config"

export default defineConfig({
  tsconfig: "./tsconfig-vitest.json",
  resolve: {
    tsconfigPaths: true
  },
  test: {
    dir: "tests/vitest",
    environment: "jsdom",
    globals: true,
    reporters: [
      "default",
      [
        "junit",
        {
          outputFile: "./build/test-results/vitest-test-results.xml"
        }
      ]
    ],
    setupFiles: ["vitest.setup.ts"]
  }
})
