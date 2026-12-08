import { fireEvent, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, describe, expect, it } from "vitest";
import { renderWithProviders } from "../../test/renderWithProviders";
import type { ExerciseImage } from "../api/generated/model";
import { ExerciseCarousel } from "./ExerciseCarousel";

const server = setupServer(http.get("https://cdn.test/*", () => new HttpResponse(null, { status: 200 })));
beforeAll(() => server.listen());
afterAll(() => server.close());
afterEach(() => server.resetHandlers());

const image = (position: number): ExerciseImage => ({ position, mediaId: `m${position}`, url: `https://cdn.test/${position}.png?sig=1` });
const three = [image(1), image(2), image(3)];
const KEY = ["/exercises/e1"] as const;

describe("ExerciseCarousel", () => {
  it("renders nothing when the exercise has no images", async () => {
    const { container } = await renderWithProviders(<ExerciseCarousel name="Bench press" images={[]} queryKey={KEY} />);
    expect(container).toBeEmptyDOMElement();
  });

  it("shows the first step with a localized alt text and the position", async () => {
    await renderWithProviders(<ExerciseCarousel name="Bench press" images={three} queryKey={KEY} />);

    expect(screen.getByRole("region", { name: "Bench press images" })).toHaveAttribute("aria-roledescription", "carousel");
    expect(screen.getByRole("img", { name: "Bench press, step 1 of 3: Start" })).toHaveAttribute("src", "https://cdn.test/1.png?sig=1");
    expect(screen.getByText("Start, 1 of 3")).toBeInTheDocument();
    expect(screen.getAllByRole("img")).toHaveLength(1);
  });

  it("moves with the next and previous buttons and disables them at the ends", async () => {
    const user = userEvent.setup();
    await renderWithProviders(<ExerciseCarousel name="Bench press" images={three} queryKey={KEY} />);
    const previous = screen.getByRole("button", { name: "Previous image" });
    const next = screen.getByRole("button", { name: "Next image" });
    expect(previous).toBeDisabled();

    await user.click(next);
    expect(screen.getByRole("img", { name: "Bench press, step 2 of 3: Key movement" })).toBeInTheDocument();
    await user.click(next);
    expect(screen.getByRole("img", { name: "Bench press, step 3 of 3: End" })).toBeInTheDocument();
    expect(next).toBeDisabled();
    await user.click(previous);
    expect(screen.getByRole("img", { name: "Bench press, step 2 of 3: Key movement" })).toBeInTheDocument();
  });

  it("moves with the arrow keys and stops at the ends", async () => {
    const user = userEvent.setup();
    await renderWithProviders(<ExerciseCarousel name="Bench press" images={three} queryKey={KEY} />);
    screen.getByRole("region", { name: "Bench press images" }).focus();

    await user.keyboard("{ArrowRight}{ArrowRight}{ArrowRight}");
    expect(screen.getByRole("img", { name: /step 3 of 3/ })).toBeInTheDocument();
    await user.keyboard("{ArrowLeft}");
    expect(screen.getByRole("img", { name: /step 2 of 3/ })).toBeInTheDocument();
    await user.keyboard("{ArrowLeft}{ArrowLeft}");
    expect(screen.getByRole("img", { name: /step 1 of 3/ })).toBeInTheDocument();
  });

  it("swipes: left goes to the next image, right to the previous, a short drag does nothing", async () => {
    await renderWithProviders(<ExerciseCarousel name="Bench press" images={three} queryKey={KEY} />);
    const stage = screen.getByTestId("carousel-stage");
    const drag = (from: number, to: number) => {
      fireEvent.pointerDown(stage, { clientX: from, pointerId: 1 });
      fireEvent.pointerUp(stage, { clientX: to, pointerId: 1 });
    };

    drag(200, 190);
    expect(screen.getByRole("img", { name: /step 1 of 3/ })).toBeInTheDocument();
    drag(200, 100);
    expect(screen.getByRole("img", { name: /step 2 of 3/ })).toBeInTheDocument();
    drag(100, 200);
    expect(screen.getByRole("img", { name: /step 1 of 3/ })).toBeInTheDocument();
  });

  it("announces the slide change through a polite live region", async () => {
    const user = userEvent.setup();
    await renderWithProviders(<ExerciseCarousel name="Bench press" images={three} queryKey={KEY} />);
    const live = screen.getByText("Start, 1 of 3");
    expect(live).toHaveAttribute("aria-live", "polite");

    await user.click(screen.getByRole("button", { name: "Next image" }));
    expect(live).toHaveTextContent("Key movement, 2 of 3");
  });

  it("never advances on its own and respects reduced motion", async () => {
    const { container } = await renderWithProviders(<ExerciseCarousel name="Bench press" images={three} queryKey={KEY} />);
    await new Promise((resolve) => setTimeout(resolve, 150));

    expect(screen.getByRole("img", { name: /step 1 of 3/ })).toBeInTheDocument();
    expect(container.querySelector("[class*='transition']:not([class*='motion-reduce:transition-none'])")).toBeNull();
  });

  it("labels two images as start and end", async () => {
    await renderWithProviders(<ExerciseCarousel name="Bench press" images={[image(1), image(2)]} queryKey={KEY} />);
    await userEvent.click(screen.getByRole("button", { name: "Next image" }));
    expect(screen.getByRole("img", { name: "Bench press, step 2 of 2: End" })).toBeInTheDocument();
  });

  it("shows a single image without controls", async () => {
    await renderWithProviders(<ExerciseCarousel name="Bench press" images={[image(1)]} queryKey={KEY} />);
    expect(screen.getByRole("img", { name: "Bench press" })).toBeInTheDocument();
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
  });

  it.each([
    ["es", "Press de banca, paso 2 de 3: Movimiento clave", "Siguiente imagen"],
    ["pt-BR", "Supino, passo 2 de 3: Movimento principal", "Próxima imagem"],
  ] as const)("localizes the alt text in %s", async (language, alt, nextLabel) => {
    const name = language === "es" ? "Press de banca" : "Supino";
    await renderWithProviders(<ExerciseCarousel name={name} images={three} queryKey={KEY} />, { language });
    await userEvent.click(screen.getByRole("button", { name: nextLabel }));
    expect(screen.getByRole("img", { name: alt })).toBeInTheDocument();
  });

  it("falls back to a note when an image fails to load, and keeps the controls working", async () => {
    const user = userEvent.setup();
    await renderWithProviders(<ExerciseCarousel name="Bench press" images={three} queryKey={KEY} />);
    const img = screen.getByRole("img", { name: /step 1 of 3/ });

    fireEvent.error(img);
    fireEvent.error(img);
    expect(screen.queryByRole("img", { name: /step 1 of 3/ })).not.toBeInTheDocument();
    const slide = screen.getByRole("group", { name: "Image 1 of 3" });
    expect(slide).toHaveAttribute("aria-roledescription", "slide");
    expect(within(slide).getByText("This image could not be loaded.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Next image" }));
    expect(screen.getByRole("img", { name: /step 2 of 3/ })).toBeInTheDocument();
  });

  it("shows the fresh URL after a failure when the owner refreshes it", async () => {
    const { rerenderUi } = await renderWithProviders(<ExerciseCarousel name="Bench press" images={three} queryKey={KEY} />);
    fireEvent.error(screen.getByRole("img", { name: /step 1 of 3/ }));

    rerenderUi(<ExerciseCarousel name="Bench press" images={[{ ...three[0]!, url: "https://cdn.test/1.png?sig=2" }, three[1]!, three[2]!]} queryKey={KEY} />);
    expect(screen.getByRole("img", { name: /step 1 of 3/ })).toHaveAttribute("src", "https://cdn.test/1.png?sig=2");
  });
});
