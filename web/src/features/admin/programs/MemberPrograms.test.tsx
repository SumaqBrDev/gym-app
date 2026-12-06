import { screen, within } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { MemberPrograms } from "./MemberPrograms";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const day = (weekday: number) => ({ id: `d${weekday}`, weekday, label: "Day", exercises: [] });
const program = (over: Record<string, unknown>) => ({ memberId: "m1", createdBy: "a1", daysPerWeek: 2, active: false, days: [day(1), day(5)], ...over });

describe("MemberPrograms", () => {
  it("lists each program with its source, weekdays and active badge, linking to its view", async () => {
    server.use(http.get(`${BASE}/members/m1/programs`, () => HttpResponse.json({ items: [
      program({ id: "p1", name: "Strength", source: "TRAINER", active: true, days: [day(5), day(1)] }),
      program({ id: "p2", name: "My own", source: "SELF" }),
    ] })));
    await renderWithProviders(<MemberPrograms memberId="m1" />);

    const items = await screen.findAllByRole("listitem");
    expect(items).toHaveLength(2);
    expect(screen.getByRole("link", { name: "New program" })).toHaveAttribute("href", "/admin/members/m1/programs/new");
    expect(within(items[0]!).getByRole("link", { name: /^Strength/ })).toHaveAttribute("href", "/admin/members/m1/programs/p1");
    expect(within(items[0]!).getByText("Trainer")).toBeInTheDocument();
    expect(within(items[0]!).getByText("Active")).toBeInTheDocument();
    expect(within(items[0]!).getByText("Monday, Friday")).toBeInTheDocument();
    expect(within(items[1]!).getByText("Self")).toBeInTheDocument();
    expect(within(items[1]!).queryByText("Active")).not.toBeInTheDocument();
  });

  it("says so when the member has no programs", async () => {
    server.use(http.get(`${BASE}/members/m1/programs`, () => HttpResponse.json({ items: [] })));
    await renderWithProviders(<MemberPrograms memberId="m1" />);

    expect(await screen.findByText("This member has no programs yet.")).toBeInTheDocument();
  });

  it("shows the translated error with a retry when the list fails", async () => {
    server.use(http.get(`${BASE}/members/m1/programs`, () => HttpResponse.json({ type: "about:blank", title: "x", status: 404, code: "NOT_FOUND" }, { status: 404, headers: { "Content-Type": "application/problem+json" } })));
    await renderWithProviders(<MemberPrograms memberId="m1" />);

    expect(await screen.findByRole("alert")).toHaveTextContent("We could not find what you were looking for.");
    expect(screen.getByRole("button", { name: "Try again" })).toBeInTheDocument();
  });
});
