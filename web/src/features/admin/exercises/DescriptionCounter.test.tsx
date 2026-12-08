import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { PlatformExerciseForm } from "../../platform/exercises/PlatformExerciseForm";
import { ExerciseForm } from "./ExerciseForm";

describe("description counter", () => {
  it("counts the characters of a custom exercise description against the 2000 limit", async () => {
    const user = userEvent.setup();
    await renderWithProviders(<ExerciseForm submitLabel="Create exercise" pending={false} onSubmit={() => undefined} />);

    expect(screen.getByText("0 / 2000")).toBeInTheDocument();
    await user.type(screen.getByLabelText("Description"), "Lie down");
    expect(screen.getByText("8 / 2000")).toBeInTheDocument();
    expect(screen.getByLabelText("Description")).toHaveAttribute("maxlength", "2000");
  });

  it("counts the characters of each language of a global exercise", async () => {
    const user = userEvent.setup();
    await renderWithProviders(<PlatformExerciseForm submitLabel="Create exercise" pending={false} onSubmit={() => undefined} />);

    expect(screen.getAllByText("0 / 2000")).toHaveLength(3);
    await user.type(screen.getAllByLabelText("Description")[0]!, "Hola");
    expect(screen.getAllByText("4 / 2000")).toHaveLength(1);
  });
});
