/// <reference types="vitest/config" />
import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

export default defineConfig({
  plugins: [react()],
  server: {
    fs: { allow: [".."] }, // the icon list is the server's
    // During development the API runs on :8080 (cd server && uv run morningserver).
    proxy: { "/api": "http://localhost:8080" },
  },
  test: { environment: "jsdom", globals: true },
});
