import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { delay, http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { UsersPage } from "./UsersPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const member = (n: number, status = "ACTIVE") => ({ id: `m${n}`, username: `member${n}`, displayName: `Member ${n}`, role: "MEMBER", status, mustChangePassword: false, trainerId: null, membershipValidUntil: "2027-01-31" });

function listReplies(reply: (params: URLSearchParams) => Response | Promise<Response>) {
  const requests: URLSearchParams[] = [];
  server.use(http.get(`${BASE}/users`, ({ request }) => {
    const params = new URL(request.url).searchParams;
    requests.push(params);
    return reply(params);
  }));
  return requests;
}
const page = (items: unknown[], total = items.length, offset = 0) => HttpResponse.json({ items, total, limit: 20, offset });

describe("UsersPage", () => {
  it("lists the users of the page's role with name, username, status and a link to the detail", async () => {
    const requests = listReplies(() => page([member(1), member(2, "PENDING")]));
    await renderWithProviders(<UsersPage role="MEMBER" />);

    const list = await screen.findByRole("list", { name: "Members" });
    expect(within(list).getAllByRole("listitem")).toHaveLength(2);
    expect(within(list).getByRole("link", { name: /Member 1/ })).toHaveAttribute("href", "/admin/members/m1");
    expect(within(list).getByText("member2")).toBeInTheDocument();
    expect(within(list).getByText("Pending")).toBeInTheDocument();
    expect(screen.getByText("Showing 1-2 of 2")).toBeInTheDocument();
    expect(requests[0]!.get("role")).toBe("MEMBER");
    expect(requests[0]!.get("limit")).toBe("20");
    expect(requests[0]!.get("offset")).toBe("0");
  });

  it("links trainers to /admin/trainers/:id", async () => {
    listReplies(() => page([{ ...member(1), id: "t1", role: "TRAINER" }]));
    await renderWithProviders(<UsersPage role="TRAINER" />);

    expect(await screen.findByRole("link", { name: /Member 1/ })).toHaveAttribute("href", "/admin/trainers/t1");
    expect(screen.getByRole("heading", { name: "Trainers" })).toBeInTheDocument();
  });

  it("shows a loading state, then an empty state with no filters", async () => {
    listReplies(() => page([]));
    await renderWithProviders(<UsersPage role="MEMBER" />);

    expect(screen.getByText("Loading...")).toBeInTheDocument();
    expect(await screen.findByText("No members yet.")).toBeInTheDocument();
  });

  it("filters by status and searches with a debounce, going back to the first page", async () => {
    const requests = listReplies(() => page([member(1)]));
    await renderWithProviders(<UsersPage role="MEMBER" />);
    const actor = userEvent.setup();
    await screen.findByRole("list", { name: "Members" });

    await actor.selectOptions(screen.getByLabelText("Status"), "DISABLED");
    await waitFor(() => expect(requests.at(-1)!.get("status")).toBe("DISABLED"));
    const before = requests.length;
    await actor.type(screen.getByLabelText("Search"), "ana");

    await waitFor(() => expect(requests.at(-1)!.get("q")).toBe("ana"));
    expect(requests.length).toBe(before + 1);
    expect(requests.at(-1)!.get("offset")).toBe("0");
  });

  it("explains an empty result of a filtered search differently", async () => {
    listReplies((params) => page(params.get("q") ? [] : [member(1)]));
    await renderWithProviders(<UsersPage role="MEMBER" />);
    const actor = userEvent.setup();
    await screen.findByRole("list", { name: "Members" });
    await actor.type(screen.getByLabelText("Search"), "zzz");

    expect(await screen.findByText("No members match your search.")).toBeInTheDocument();
  });

  it("pages with limit and offset and shows the total", async () => {
    const requests = listReplies((params) => page([member(Number(params.get("offset")) + 1)], 45, Number(params.get("offset"))));
    await renderWithProviders(<UsersPage role="MEMBER" />);
    const actor = userEvent.setup();
    await screen.findByText("Member 1");

    expect(screen.getByText("Showing 1-1 of 45")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Previous page" })).toBeDisabled();
    await actor.click(screen.getByRole("button", { name: "Next page" }));
    await screen.findByText("Member 21");

    expect(requests.at(-1)!.get("offset")).toBe("20");
    expect(screen.getByRole("button", { name: "Previous page" })).toBeEnabled();
  });

  it("keeps the current page while typing and only goes back to the first page when the debounced query changes", async () => {
    const requests = listReplies((params) => page([member(Number(params.get("offset")) + 1)], 45, Number(params.get("offset"))));
    await renderWithProviders(<UsersPage role="MEMBER" />);
    const actor = userEvent.setup();
    await screen.findByText("Member 1");
    await actor.click(screen.getByRole("button", { name: "Next page" }));
    await screen.findByText("Member 21");
    const before = requests.length;
    await actor.type(screen.getByLabelText("Search"), "ana");

    expect(requests).toHaveLength(before);
    await waitFor(() => expect(requests.at(-1)!.get("q")).toBe("ana"));
    expect(requests.at(-1)!.get("offset")).toBe("0");
    expect(requests.slice(before).every((params) => params.get("q") === "ana")).toBe(true);
  });

  it("clamps to the last page when the current page comes back empty while the total is positive", async () => {
    const requests = listReplies((params) => {
      const offset = Number(params.get("offset"));
      return offset >= 20 ? page([], 20, offset) : page([member(offset + 1)], 45, offset);
    });
    await renderWithProviders(<UsersPage role="MEMBER" />);
    const actor = userEvent.setup();
    await screen.findByText("Member 1");
    await actor.click(screen.getByRole("button", { name: "Next page" }));

    await waitFor(() => expect(requests.at(-1)!.get("offset")).toBe("0"));
    expect(await screen.findByText("Member 1")).toBeInTheDocument();
    expect(screen.queryByText("No members yet.")).not.toBeInTheDocument();
  });

  it("clamps to the page that holds the last row while the clamped page is still loading", async () => {
    let total = 65;
    let slow = false;
    const requests = listReplies(async (params) => {
      const offset = Number(params.get("offset"));
      if (slow && offset === 40) await delay(150);
      return offset >= total ? page([], total, offset) : page([member(offset + 1)], total, offset);
    });
    const { queryClient } = await renderWithProviders(<UsersPage role="MEMBER" />);
    const actor = userEvent.setup();
    await screen.findByText("Member 1");
    for (const next of ["Member 21", "Member 41", "Member 61"]) {
      await actor.click(screen.getByRole("button", { name: "Next page" }));
      await screen.findByText(next);
    }
    total = 45;
    slow = true;
    queryClient.removeQueries({ predicate: (query) => (query.queryKey[1] as { offset?: number }).offset !== 60 });
    const before = requests.length;
    await queryClient.invalidateQueries();

    expect(await screen.findByText("Member 41")).toBeInTheDocument();
    expect(requests.slice(before).map((params) => params.get("offset"))).toEqual(["60", "40"]);
  });

  it("shows a translated error with a retry", async () => {
    let fail = true;
    listReplies(() => fail ? HttpResponse.json({ type: "about:blank", title: "x", status: 503, code: "SERVICE_UNAVAILABLE" }, { status: 503, headers: { "Content-Type": "application/problem+json" } }) : page([member(1)]));
    await renderWithProviders(<UsersPage role="MEMBER" />);
    const actor = userEvent.setup();

    expect(await screen.findByRole("alert")).toHaveTextContent("The service is temporarily unavailable. Try again in a moment.");
    fail = false;
    await actor.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByText("Member 1")).toBeInTheDocument();
  });


  it("offers the approval states in the status filter and asks the API for awaiting approval", async () => {
    const requests = listReplies(() => page([member(1, "AWAITING_APPROVAL"), member(2, "REJECTED")]));
    await renderWithProviders(<UsersPage role="MEMBER" />);
    const actor = userEvent.setup();

    const list = await screen.findByRole("list", { name: "Members" });
    expect(within(list).getByText("Awaiting approval")).toBeInTheDocument();
    expect(within(list).getByText("Rejected")).toBeInTheDocument();
    await actor.selectOptions(screen.getByLabelText("Status"), "Awaiting approval");

    await waitFor(() => expect(requests.at(-1)!.get("status")).toBe("AWAITING_APPROVAL"));
    await actor.selectOptions(screen.getByLabelText("Status"), "Rejected");
    await waitFor(() => expect(requests.at(-1)!.get("status")).toBe("REJECTED"));
  });
});
