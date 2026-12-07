import { fireEvent, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { ProgramBuilder } from "./ProgramBuilder";

describe("ProgramBuilder", () => {
  it("reports whether it is dirty in the very handler that changes the draft, not after a render", async () => {
    const reported: boolean[] = [];
    await renderWithProviders(
      <ProgramBuilder initial={{ name: "Strength", days: [] }} submitLabel="Save" pending={false} onSubmit={() => undefined} onCancel={() => undefined} onDraftChange={(dirty) => reported.push(dirty)} />,
    );
    const field = screen.getByLabelText("Program name");

    fireEvent.change(field, { target: { value: "Power" } });
    fireEvent.change(field, { target: { value: "Strength" } });

    expect(reported).toEqual([true, false]);
  });
});
