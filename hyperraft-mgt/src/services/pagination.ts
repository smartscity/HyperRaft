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
