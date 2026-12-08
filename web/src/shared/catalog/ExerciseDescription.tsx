/** Splits a description into its paragraphs: blocks separated by blank lines (CRLF tolerated), empty ones dropped. */
function paragraphsOf(text: string): string[] {
  return text.replaceAll("\r\n", "\n").split(/\n{2,}/).map((block) => block.trim()).filter((block) => block !== "");
}

/** A plain-text description: one paragraph per block, single line breaks kept; never interpreted as markup. */
export function ExerciseDescription({ text }: Readonly<{ text: string }>) {
  const paragraphs = paragraphsOf(text);
  if (paragraphs.length === 0) return null;
  return (
    <div className="flex flex-col gap-gutter-sm">
      {paragraphs.map((paragraph, index) => <p key={`${index}-${paragraph.length}`} className="whitespace-pre-line text-body-md text-light-on-surface">{paragraph}</p>)}
    </div>
  );
}
