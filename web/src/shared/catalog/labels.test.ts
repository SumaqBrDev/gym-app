import { describe, expect, it } from "vitest";
import { createI18n, SUPPORTED_LANGUAGES } from "../../i18n";
import { EQUIPMENT, equipmentKey, MUSCLE_GROUPS, muscleGroupKey } from "./labels";

describe("catalog labels", () => {
  it("lists every enum value", () => {
    expect(MUSCLE_GROUPS).toHaveLength(13);
    expect(EQUIPMENT).toHaveLength(8);
  });

  it.each([...SUPPORTED_LANGUAGES])("labels every muscle group and equipment in %s", async (language) => {
    const i18n = await createI18n(language);
    const keys = [...MUSCLE_GROUPS.map(muscleGroupKey), ...EQUIPMENT.map(equipmentKey)];
    for (const key of keys) expect(i18n.exists(key), key).toBe(true);
  });
});
