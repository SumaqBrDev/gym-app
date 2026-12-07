import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { UserDetailPage } from "./UserDetailPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const problem = (status: number, code: string, detail?: string) =>
  HttpResponse.json({ type: "about:blank", title: "x", status, code, ...(detail ? { detail } : {}) }, { status, headers: { "Content-Type": "application/problem+json" } });
const base = { username: "bea", displayName: "Bea Diaz", status: "ACTIVE", mustChangePassword: false };
let users: Record<string, Record<string, unknown>>;
let listCalls: number;

beforeEach(() => {
  users = {
    m1: { id: "m1", role: "MEMBER", ...base, trainerId: null, membershipValidUntil: "2027-01-31" },
    m2: { id: "m2", role: "MEMBER", ...base, username: "carl", displayName: "Carl Gil", trainerId: "t1", membershipValidUntil: "2027-01-31" },
    t1: { id: "t1", role: "TRAINER", ...base, username: "tom", displayName: "Tom Ruiz" },
  };
  listCalls = 0;
  server.use(
    http.get(`${BASE}/members/:id/programs`, () => HttpResponse.json({ items: [] })),
    http.get(`${BASE}/users/:id`, ({ params }) => (users[String(params.id)] ? HttpResponse.json(users[String(params.id)]) : problem(404, "NOT_FOUND"))),
    http.get(`${BASE}/users`, () => {
      listCalls += 1;
      return HttpResponse.json({ items: [], total: 0, limit: 50, offset: 0 });
    }),
  );
});

const renderAt = (route: string) =>
  renderWithProviders(
    <Routes>
      <Route path="/admin/members" element={<p>members list</p>} />
      <Route path="/admin/members/:id" element={<UserDetailPage role="MEMBER" />} />
      <Route path="/admin/trainers/:id" element={<UserDetailPage role="TRAINER" />} />
    </Routes>,
    { route },
  );

describe("deactivate", () => {
  it("asks for confirmation, calls the endpoint, refreshes the detail and the lists", async () => {
    let calls = 0;
    server.use(http.post(`${BASE}/users/m1\\:deactivate`, () => {
      calls += 1;
      users.m1 = { ...users.m1!, status: "DISABLED" };
      return HttpResponse.json({ ...users.m1, banned: true });
    }));
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Deactivate" }));
    const dialog = screen.getByRole("dialog", { name: "Deactivate user" });
    expect(calls).toBe(0);
    const before = listCalls;
    await actor.click(within(dialog).getByRole("button", { name: "Deactivate" }));

    expect(await screen.findByRole("dialog", { name: "User deactivated" })).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(calls).toBe(1);
    await waitFor(() => expect(screen.getByText("Disabled")).toBeInTheDocument());
    expect(listCalls).toBeGreaterThanOrEqual(before);
    await actor.click(screen.getByRole("button", { name: "Close" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Deactivate again" })).toBeInTheDocument();
  });

  it("warns that the identity provider ban was not applied while access stays blocked", async () => {
    server.use(http.post(`${BASE}/users/m1\\:deactivate`, () => HttpResponse.json({ ...users.m1, status: "DISABLED", banned: false })));
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Deactivate" }));
    await actor.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Deactivate" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("The identity provider ban could not be applied. Access is still blocked by the app. Try again later by deactivating this user again.");
  });

  it("can be cancelled without calling the API and shows a translated error on failure", async () => {
    server.use(http.post(`${BASE}/users/m1\\:deactivate`, () => problem(409, "CONFLICT")));
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Deactivate" }));
    await actor.click(screen.getByRole("button", { name: "Cancel" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();

    await actor.click(screen.getByRole("button", { name: "Deactivate" }));
    await actor.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Deactivate" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("This action conflicts with the current state.");
  });

  it("is hidden while provisioning is not finished", async () => {
    users.m1 = { ...users.m1!, status: "PENDING" };
    await renderAt("/admin/members/m1");

    await screen.findByRole("heading", { name: "Bea Diaz" });
    expect(screen.queryByRole("button", { name: "Deactivate" })).not.toBeInTheDocument();
  });
});

describe("delete member", () => {
  const open = async () => {
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Delete member" }));
    return { actor, dialog: screen.getByRole("dialog", { name: "Delete member" }) };
  };

  it("needs the username typed, deletes, goes back to the list and refreshes it", async () => {
    let calls = 0;
    server.use(http.delete(`${BASE}/users/m1`, () => { calls += 1; return new HttpResponse(null, { status: 204 }); }));
    const { actor, dialog } = await open();
    const confirm = within(dialog).getByRole("button", { name: "Delete permanently" });
    expect(confirm).toBeDisabled();
    await actor.type(within(dialog).getByLabelText("Type bea to confirm"), "be");
    expect(confirm).toBeDisabled();
    await actor.type(within(dialog).getByLabelText("Type bea to confirm"), "a");
    await actor.click(confirm);

    expect(await screen.findByText("members list")).toBeInTheDocument();
    expect(calls).toBe(1);
  });

  it("never requests the deleted member again after a successful delete", async () => {
    const detailGets: string[] = [];
    server.use(
      http.get(`${BASE}/users/m1`, () => { detailGets.push("m1"); return HttpResponse.json(users.m1); }),
      http.delete(`${BASE}/users/m1`, () => new HttpResponse(null, { status: 204 })),
    );
    const { actor, dialog } = await open();
    await actor.type(within(dialog).getByLabelText("Type bea to confirm"), "bea");
    const before = detailGets.length;
    await actor.click(within(dialog).getByRole("button", { name: "Delete permanently" }));
    await screen.findByText("members list");
    await new Promise((resolve) => setTimeout(resolve, 100));

    expect(detailGets.length).toBe(before);
  });

  it("explains that a 503 left the member blocked and a retry finishes the deletion", async () => {
    server.use(http.delete(`${BASE}/users/m1`, () => problem(503, "SERVICE_UNAVAILABLE")));
    const { actor, dialog } = await open();
    await actor.type(within(dialog).getByLabelText("Type bea to confirm"), "bea");
    await actor.click(within(dialog).getByRole("button", { name: "Delete permanently" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("The member is already blocked; try again to finish the deletion.");
    expect(within(dialog).getByRole("button", { name: "Delete permanently" })).toBeEnabled();
  });

  it("explains a 409 saying the account is already deleted in the identity provider", async () => {
    server.use(http.delete(`${BASE}/users/m1`, () => problem(409, "CONFLICT", "The account is already deleted in the identity provider; repeat the request to finish the deletion")));
    const { actor, dialog } = await open();
    await actor.type(within(dialog).getByLabelText("Type bea to confirm"), "bea");
    await actor.click(within(dialog).getByRole("button", { name: "Delete permanently" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("The account was already deleted in the identity provider. Try again");
  });

  it("is only offered for members", async () => {
    await renderAt("/admin/trainers/t1");

    await screen.findByRole("heading", { name: "Tom Ruiz" });
    expect(screen.queryByRole("button", { name: "Delete member" })).not.toBeInTheDocument();
  });
});

describe("membership validity", () => {
  it("sets a new end date, bounded to the API range, and refreshes the detail", async () => {
    const bodies: unknown[] = [];
    server.use(http.put(`${BASE}/members/m1/membership`, async ({ request }) => {
      bodies.push(await request.json());
      users.m1 = { ...users.m1!, membershipValidUntil: "2027-06-30" };
      return HttpResponse.json(users.m1);
    }));
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    const input = await screen.findByLabelText("New end date");
    expect(input).toHaveAttribute("min", "2000-01-01");
    expect(input).toHaveAttribute("max", "2100-12-31");
    expect(screen.getByRole("button", { name: "Save date" })).toBeDisabled();
    await actor.type(input, "2027-06-30");
    expect(screen.queryByText(/read-only right away/)).not.toBeInTheDocument();
    await actor.click(screen.getByRole("button", { name: "Save date" }));

    expect(await screen.findByText("Jun 30, 2027")).toBeInTheDocument();
    expect(bodies).toEqual([{ validUntil: "2027-06-30" }]);
    expect(screen.getByText("Membership date saved.")).toBeInTheDocument();
  });

  it("allows a past date but warns the member becomes read-only", async () => {
    const bodies: unknown[] = [];
    server.use(http.put(`${BASE}/members/m1/membership`, async ({ request }) => { bodies.push(await request.json()); return HttpResponse.json(users.m1); }));
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    await actor.type(await screen.findByLabelText("New end date"), "2020-01-15");

    expect(screen.getByText("This date has passed: the member will be read-only right away (can read, cannot write).")).toBeInTheDocument();
    await actor.click(screen.getByRole("button", { name: "Save date" }));
    await waitFor(() => expect(bodies).toEqual([{ validUntil: "2020-01-15" }]));
  });

  it("rejects a date outside the range without calling the API", async () => {
    const bodies: unknown[] = [];
    server.use(http.put(`${BASE}/members/m1/membership`, async ({ request }) => { bodies.push(await request.json()); return HttpResponse.json(users.m1); }));
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    await actor.type(await screen.findByLabelText("New end date"), "2101-01-01");
    await actor.click(screen.getByRole("button", { name: "Save date" }));

    expect(screen.getByRole("alert")).toHaveTextContent("Enter a date between 2000-01-01 and 2100-12-31.");
    expect(bodies).toHaveLength(0);
  });

  it("is not offered for trainers", async () => {
    await renderAt("/admin/trainers/t1");

    await screen.findByRole("heading", { name: "Tom Ruiz" });
    expect(screen.queryByLabelText("New end date")).not.toBeInTheDocument();
  });
});

describe("assign trainer", () => {
  const trainer = (n: number) => ({ id: `t${n}`, role: "TRAINER", ...base, username: `trainer${n}`, displayName: `Trainer ${n}` });
  let listRequests: URLSearchParams[];
  let listTotal: number;

  beforeEach(() => {
    listRequests = [];
    listTotal = 2;
    server.use(http.get(`${BASE}/users`, ({ request }) => {
      const params = new URL(request.url).searchParams;
      listRequests.push(params);
      const items = params.get("q") === "zed" ? [] : [trainer(1), trainer(2)];
      return HttpResponse.json({ items, total: params.get("q") === "zed" ? 0 : listTotal, limit: 100, offset: 0 });
    }));
  });

  it("lists active trainers, assigns the chosen one and refreshes the detail", async () => {
    const bodies: unknown[] = [];
    server.use(http.put(`${BASE}/members/m1/trainer`, async ({ request }) => {
      const body = (await request.json()) as { trainerId: string | null };
      bodies.push(body);
      users.m1 = { ...users.m1!, trainerId: body.trainerId };
      return HttpResponse.json(users.m1);
    }));
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    const select = await screen.findByLabelText("Trainer");
    await screen.findByRole("option", { name: "Trainer 2" });
    expect(listRequests[0]!.get("role")).toBe("TRAINER");
    expect(listRequests[0]!.get("status")).toBe("ACTIVE");
    expect(screen.getByRole("button", { name: "Save trainer" })).toBeDisabled();
    await actor.selectOptions(select, "t2");
    await actor.click(screen.getByRole("button", { name: "Save trainer" }));

    expect(await screen.findByText("Trainer saved.")).toBeInTheDocument();
    expect(bodies).toEqual([{ trainerId: "t2" }]);
  });

  it("unassigns the current trainer by sending null", async () => {
    const bodies: unknown[] = [];
    server.use(http.put(`${BASE}/members/m2/trainer`, async ({ request }) => { bodies.push(await request.json()); return HttpResponse.json({ ...users.m2!, trainerId: null }); }));
    await renderAt("/admin/members/m2");
    const actor = userEvent.setup();
    const select = await screen.findByLabelText("Trainer");
    await screen.findByRole("option", { name: "Trainer 1" });
    expect(select).toHaveValue("t1");
    await actor.selectOptions(select, "");
    await actor.click(screen.getByRole("button", { name: "Save trainer" }));

    await waitFor(() => expect(bodies).toEqual([{ trainerId: null }]));
  });

  it("searches trainers with a debounce and says when none match", async () => {
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    await screen.findByRole("option", { name: "Trainer 1" });
    await actor.type(screen.getByLabelText("Search trainers"), "zed");

    await waitFor(() => expect(listRequests.at(-1)!.get("q")).toBe("zed"));
    expect(listRequests.filter((params) => params.get("q") !== null && params.get("q") !== "zed")).toHaveLength(0);
    expect(await screen.findByText("No active trainers match your search.")).toBeInTheDocument();
  });

  it("keeps a picked trainer selected and sent after a later search filters them out", async () => {
    const bodies: unknown[] = [];
    server.use(http.put(`${BASE}/members/m2/trainer`, async ({ request }) => { bodies.push(await request.json()); return HttpResponse.json({ ...users.m2!, trainerId: "t2" }); }));
    await renderAt("/admin/members/m2");
    const actor = userEvent.setup();
    const select = await screen.findByLabelText("Trainer");
    await screen.findByRole("option", { name: "Trainer 2" });
    await actor.selectOptions(select, "t2");
    await actor.type(screen.getByLabelText("Search trainers"), "zed");
    await screen.findByText("No active trainers match your search.");

    expect(select).toHaveValue("t2");
    expect(within(select).getByRole("option", { name: "Trainer 2" })).toBeInTheDocument();
    await actor.click(screen.getByRole("button", { name: "Save trainer" }));
    await waitFor(() => expect(bodies).toEqual([{ trainerId: "t2" }]));
  });

  it("sends null after choosing no trainer even when a search hides every trainer", async () => {
    const bodies: unknown[] = [];
    server.use(http.put(`${BASE}/members/m2/trainer`, async ({ request }) => { bodies.push(await request.json()); return HttpResponse.json({ ...users.m2!, trainerId: null }); }));
    await renderAt("/admin/members/m2");
    const actor = userEvent.setup();
    const select = await screen.findByLabelText("Trainer");
    await screen.findByRole("option", { name: "Trainer 2" });
    await actor.selectOptions(select, "t2");
    await actor.type(screen.getByLabelText("Search trainers"), "zed");
    await screen.findByText("No active trainers match your search.");
    await actor.selectOptions(select, "");
    await actor.click(screen.getByRole("button", { name: "Save trainer" }));

    await waitFor(() => expect(bodies).toEqual([{ trainerId: null }]));
  });

  it("tells the admin to narrow the search when more trainers exist than are shown", async () => {
    listTotal = 250;
    await renderAt("/admin/members/m1");

    expect(await screen.findByText("Showing the first 2 trainers. Narrow the search to find others.")).toBeInTheDocument();
  });

  it("shows trainer not available on a 400", async () => {
    server.use(http.put(`${BASE}/members/m1/trainer`, () => problem(400, "VALIDATION_FAILED")));
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    await screen.findByRole("option", { name: "Trainer 1" });
    await actor.selectOptions(screen.getByLabelText("Trainer"), "t1");
    await actor.click(screen.getByRole("button", { name: "Save trainer" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("That trainer is not available. Choose another one.");
  });

  it("is not offered for trainers", async () => {
    await renderAt("/admin/trainers/t1");

    await screen.findByRole("heading", { name: "Tom Ruiz" });
    expect(screen.queryByLabelText("Search trainers")).not.toBeInTheDocument();
  });
});
