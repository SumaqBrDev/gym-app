import { describe, expect, it } from "vitest";
import { renderWithProviders } from "../../test/renderWithProviders";
import { ExerciseDescription } from "./ExerciseDescription";

describe("ExerciseDescription", () => {
  it("renders one paragraph per block separated by blank lines", async () => {
    const { container } = await renderWithProviders(<ExerciseDescription text={"First block.\n\nSecond block.\r\n\r\nThird block."} />);

    expect([...container.querySelectorAll("p")].map((p) => p.textContent)).toEqual(["First block.", "Second block.", "Third block."]);
  });

  it("keeps single line breaks inside a paragraph", async () => {
    const { container } = await renderWithProviders(<ExerciseDescription text={"Line one\nLine two"} />);

    const paragraph = container.querySelector("p")!;
    expect(paragraph.textContent).toBe("Line one\nLine two");
    expect(paragraph.className).toContain("whitespace-pre-line");
  });

  it("renders text as text, never as markup", async () => {
    const { container } = await renderWithProviders(<ExerciseDescription text={"<b>bold</b>"} />);
    expect(container.querySelector("b")).toBeNull();
    expect(container).toHaveTextContent("<b>bold</b>");
  });

  it("renders nothing for an empty description", async () => {
    const { container } = await renderWithProviders(<ExerciseDescription text={"  \n\n "} />);
    expect(container).toBeEmptyDOMElement();
  });
});
