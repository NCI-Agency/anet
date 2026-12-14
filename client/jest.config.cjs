module.exports = {
  extensionsToTreatAsEsm: [".ts", ".tsx"],
  moduleDirectories: ["platform/node", "src", "node_modules"],
  moduleNameMapper: {
    // Avoid a CommonJS require(esm) cycle through graphql-tag and graphql.
    "^graphql-tag$": "<rootDir>/node_modules/graphql-tag/lib/index.js",
    "^.+\\.(jpg|jpeg|png|gif|eot|otf|webp|svg|ttf|woff|woff2|mp4|webm|wav|mp3|m4a|aac|oga)$":
      "<rootDir>/config/jest/FileStub.cjs",
    "^.+\\.css$": "<rootDir>/config/jest/CSSStub.cjs"
  },
  reporters: [
    "default",
    [
      "jest-junit",
      {
        outputDirectory: "./build/test-results",
        outputName: "jest-test-results.xml"
      }
    ]
  ],
  setupFiles: ["<rootDir>/config/polyfills.cjs"],
  setupFilesAfterEnv: ["<rootDir>/jest-setup.cjs"],
  testEnvironment: "jsdom",
  transform: {
    "^.+\\.(m?js|jsx)$": "babel-jest",
    "^.+\\.tsx?$": ["ts-jest", { useESM: true }]
  }
}
