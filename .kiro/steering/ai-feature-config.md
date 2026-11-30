# AI feature config

Every Gemini feature is registered in `AiFeatureCatalog` and stores its override in `ai_feature_configs`. The settings screen (`/settings/ai`, resource `AI_SETTINGS`) lists those rows. The yaml model and the prompt in code are the fallback until an admin saves a choice.

When you add a feature that calls Gemini:

1. Add a code to `AiFeatureCode` and a definition in `AiFeatureCatalog`: names in Russian and Polish, whether a text sample can test it, the yaml model supplier, the default instruction supplier, and the credential endpoint of that feature.
2. Read the model with `AiRuntimeConfig.model(code, yamlDefault)` and the instruction with `AiRuntimeConfig.instruction(code, codeDefault)` at the call site. Do not leave a private model property or a hardcoded prompt as the only source.
3. Leave `testable` false when the call needs a file, a photo, a web page, or business data. A text-only dry run may be testable.
4. The startup seeder inserts the row. Do not add a second liquibase seed for the feature. `AI_SETTINGS` already guards the screen.
5. Do not put the instruction text on a dashboard dataset. It stays on this screen.
