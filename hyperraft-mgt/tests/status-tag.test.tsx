import { renderToString } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";

vi.mock("@umijs/max", () => ({
	useIntl: () => ({
		formatMessage: ({
			id,
			defaultMessage,
		}: {
			id: string;
			defaultMessage?: string;
		}) => (id === "status.SUCCEEDED" ? "Succeeded" : defaultMessage || id),
	}),
}));

import StatusTag from "../src/components/StatusTag";

describe("StatusTag", () => {
	it("renders the shared operation status presentation", () => {
		expect(renderToString(<StatusTag value="SUCCEEDED" />)).toContain(
			"Succeeded",
		);
	});
});
