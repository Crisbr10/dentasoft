// PreToolUse hook: stops the commands that could damage this computer or skip a review, also
// with bypassPermissions. See «Protección del equipo» in AGENTS.md.
//
// It must never let a call through because of its own failure. A non-zero exit code other than
// 2 would, so everything is caught here, the rules are loaded inside the try, and settings.json
// adds `"onFailure": "block"` for what this file cannot catch (Node missing, a timeout).
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');

function refuse(message) {
  process.stderr.write(`${message}\n`);
  process.exitCode = 2;
}

try {
  const chunks = [];
  for await (const chunk of process.stdin) chunks.push(chunk);
  const input = JSON.parse(Buffer.concat(chunks).toString('utf8'));
  if (!input.tool_name || !input.tool_input || !input.cwd) throw new Error('incomplete input');

  const { Blocked, Guard } = await import('./guard/rules.mjs');
  try {
    const confirmation = new Guard({ root: ROOT, cwd: input.cwd }).check(
      input.tool_name,
      input.tool_input,
    );
    if (confirmation) {
      const hookSpecificOutput = {
        hookEventName: 'PreToolUse',
        permissionDecision: 'ask',
        permissionDecisionReason: confirmation,
      };
      process.stdout.write(JSON.stringify({ hookSpecificOutput }));
    }
  } catch (error) {
    if (!(error instanceof Blocked)) throw error;
    refuse(`Bloqueado por la protección del equipo: ${error.message}`);
  }
} catch (error) {
  // The command is not in the message: it may hold something private.
  refuse(
    `La protección del equipo ha fallado y por eso bloquea (${error?.name}: ${error?.message}).
Claude: para y avisa a Cristhian. No intentes arreglarla ni rodearla.
Cristhian: para desactivarla, ejecuta en tu terminal
  Remove-Item '${ROOT}\\.claude\\settings.json'
y para volver a activarla
  git -C '${ROOT}' restore .claude/settings.json`,
  );
}
