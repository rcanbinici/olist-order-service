import { listScenario, warmupThenMeasure } from '../lib/scenario.js';

export { handleSummary } from '../lib/scenario.js';

const scenario = listScenario('list-status');

export const options = warmupThenMeasure();
export const setup = scenario.setup;
export default scenario.run;
