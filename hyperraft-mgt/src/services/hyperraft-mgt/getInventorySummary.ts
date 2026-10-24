// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 GET /api/v1/inventory/summary */
export async function getInventorySummary(options?: { [key: string]: any }) {
  return request<API.InventorySummary>("/api/v1/inventory/summary", {
    method: "GET",
    ...(options || {}),
  });
}
