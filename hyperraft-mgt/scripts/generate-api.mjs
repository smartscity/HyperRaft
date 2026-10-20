import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";

const require = createRequire(import.meta.url);
const pluginRequire = createRequire(require.resolve("@umijs/max-plugin-openapi"));
const { generateService } = pluginRequire("@umijs/openapi");

// The Max plugin omits the generator's customType hook. Use the same bundled
// generator directly so OpenAPI nullable values survive in the browser types.
function nullableTypes(value) {
	if (!value || typeof value !== "object") return value;
	if (Array.isArray(value)) return value.map(nullableTypes);
	const { nullable, ...schema } = value;
	const mapped = Object.fromEntries(
		Object.entries(schema).map(([key, entry]) => [key, nullableTypes(entry)]),
	);
	return nullable ? { anyOf: [mapped, { type: "null" }] } : mapped;
}

await generateService({
	projectName: "hyperraft-mgt",
	schemaPath: fileURLToPath(new URL("../config/admin-api.json", import.meta.url)),
	serversPath: fileURLToPath(new URL("../src/services", import.meta.url)),
	requestLibPath: "import { request } from '@umijs/max'",
	hook: {
		customType: (schema, namespace, original) =>
			original(nullableTypes(schema), namespace),
	},
});
