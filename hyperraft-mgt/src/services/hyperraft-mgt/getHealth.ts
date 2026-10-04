// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 GET /api/v1/health */
export async function getHealth(options?: { [key: string]: any }) {
  return request<API.Health>("/api/v1/health", {
    method: "GET",
    ...(options || {}),
  });
}
