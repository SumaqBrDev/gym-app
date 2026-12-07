import { Equipment, MuscleGroup } from "../api/generated/model";

/** Every muscle group, in the order a picker shows them. */
export const MUSCLE_GROUPS: readonly MuscleGroup[] = Object.values(MuscleGroup);

/** Every piece of equipment, in the order a picker shows them. */
export const EQUIPMENT: readonly Equipment[] = Object.values(Equipment);

/** Translation key of a muscle group's label. */
export const muscleGroupKey = (value: MuscleGroup): string => `catalog.muscleGroup.${value}`;

/** Translation key of a piece of equipment's label. */
export const equipmentKey = (value: Equipment): string => `catalog.equipment.${value}`;
