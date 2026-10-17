import { renderToString } from "react-dom/server";
import { expect, it, vi } from "vitest";

vi.mock("@umijs/max", () => ({
	getLocale: () => "en-SG",
	getIntl: () => ({
		locale: "en-US",
		formatMessage: ({ id }: { id: string }) => id,
	}),
	setLocale: vi.fn(),
}));

import { layout } from "../src/app";

it("offers Chinese when the browser locale falls back from en-SG to English", () => {
	const config = layout({} as never);
	const actions = config.actionsRender?.({} as never);
	expect(renderToString(<>{actions}</>)).toContain("中文");
});
