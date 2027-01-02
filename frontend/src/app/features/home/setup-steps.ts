import { StepState } from '../../api/models/step-state';
import { HOURS_FRAGMENT, ROOMS_FRAGMENT } from '../clinic/clinic-rules';
import { sectionAddress } from '../configuration/configuration-sections';

export type SetupStepId = NonNullable<StepState['step']>;
export type SetupState = NonNullable<StepState['state']>;

/** Where each step of the setup is done: an address of the configuration, and a part of it. */
export const SETUP_LINKS: Readonly<
  Record<SetupStepId, { readonly address: string; readonly fragment?: string }>
> = {
  OPENING_HOURS: { address: sectionAddress('CLINIC'), fragment: HOURS_FRAGMENT },
  ROOMS: { address: sectionAddress('CLINIC'), fragment: ROOMS_FRAGMENT },
  TEAM: { address: sectionAddress('USERS_AND_ROLES') },
  PRACTITIONERS: { address: sectionAddress('PRACTITIONERS') },
  SCHEDULES: { address: sectionAddress('AGENDA') },
};
