import { describe, expect, it } from "vitest";

import { isAllowed, safeQuery } from "./proxy-rules";
import { SseParser } from "./sse";

describe("SseParser", () => {
  it("parses events split across chunks", () => {
    const p = new SseParser();
    expect(p.push('event: meta\ndata: {"a":')).toEqual([]);
    expect(p.push('1}\n\nevent: token\ndata: {"text":"hi"}\n\n')).toEqual([
      { event: "meta", data: { a: 1 } },
      { event: "token", data: { text: "hi" } },
    ]);
  });

  it("handles CRLF", () => {
    expect(new SseParser().push('event: done\r\ndata: {}\r\n\r\n')).toEqual([{ event: "done", data: {} }]);
  });
});

describe("proxy rules", () => {
  it("allows only known routes and methods", () => {
    expect(isAllowed("chat", "POST")).toBe(true);
    expect(isAllowed("chat", "GET")).toBe(false);
    expect(isAllowed("conversations/123e4567-e89b-12d3-a456-426614174000", "DELETE")).toBe(true);
    expect(isAllowed("../health", "GET")).toBe(false);
    expect(isAllowed("admin/users", "GET")).toBe(false);
  });

  it("filters query params", () => {
    expect(safeQuery(new URLSearchParams("limit=50&evil=1&offset=abc"))).toBe("?limit=50");
  });
});
