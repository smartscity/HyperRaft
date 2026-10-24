export type Page<T> = {
	items: T[];
	total: number;
	current: number;
	pageSize: number;
};

export function pageParams(current = 1, pageSize = 20) {
	const size = Math.min(100, Math.max(1, pageSize));
	return { offset: (Math.max(1, current) - 1) * size, limit: size };
}

export function toPage<T>(
	response: { items?: T[]; total?: number },
	current: number,
	pageSize: number,
): Page<T> {
	return {
		items: response.items || [],
		total: response.total || 0,
		current,
		pageSize,
	};
}

/** Maps table controls to the server query; cleared filters are omitted. */
export function inventoryParams(
	params: {
		current?: number;
		pageSize?: number;
		search?: string;
		health?: API.GroupSummary["health"];
		state?: string;
		membership?: string;
		leader?: string;
	},
	sort: Record<string, "ascend" | "descend" | null>,
) {
	const { current, pageSize, ...filters } = params;
	const selected = Object.entries(sort).find(([, direction]) => direction);
	return {
		...pageParams(current, pageSize),
		...Object.fromEntries(
			Object.entries(filters).filter(
				([, value]) => value !== undefined && value !== null && value !== "",
			),
		),
		...(selected
			? {
					sortField: selected[0],
					sortOrder:
						selected[1] === "descend" ? ("desc" as const) : ("asc" as const),
				}
			: {}),
	};
}
