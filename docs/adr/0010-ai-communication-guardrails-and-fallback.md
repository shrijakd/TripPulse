# ADR 0010: AI communication: facts-only prompts, deterministic guardrails, a template that always works

- Status: Accepted
- Date: 2026-12-07

## Context

Every saga outcome needs two texts: a message to the customer, in their language, and a short
summary for the travel agent. An LLM writes these well, but it can also invent things, and in
travel the inventions that hurt are specific: a refund amount nobody approved, a departure time
that is wrong, a confirmation code that does not exist, or "you have been rebooked" when the saga
rolled back. The spec asks for a pluggable provider, prompt templates, structured output,
guardrails ("no made-up prices or times; only facts from the event") and a fallback template.

The service is not on the decision-latency path (the 2 s SLO ends when the saga decides), but it
does sit behind a storm: hundreds of outcomes can arrive in a minute.

## Decisions

**1. Spring AI's `ChatModel` behind a `MessageDrafter` port; the provider is configuration.**
`spring.ai.model.chat` (env `TRIPPULSE_LLM_PROVIDER`) selects `anthropic`, `openai` (also any
OpenAI-compatible server), `ollama`, or `none`. The default is `none`: `docker compose up` needs no
API key, and every message comes from the template. Every other model type the starters bring
(embeddings, images, audio, moderation) is switched off, because their auto-configuration is on
by default and would demand keys. The default Anthropic model is `claude-opus-5-5`.

**2. One fact sheet feeds both the prompt and the guardrails.** `FactSheet` renders the outcome as
text, with every time in one fixed format (`2026-12-07 14:00 UTC`). The guardrails allow exactly
the numbers, clock times and reference codes that appear in that text. The prompt and the checks
cannot drift apart: a fact added to the sheet becomes allowed, and anything else is rejected.
The sheet has two sections. The customer section is what the customer may be told. The agent
section adds the saga id, the failed step and the failure reason (internal URLs removed), which
may appear in the agent summary but not in the customer message.

**3. Deterministic guardrails, run on every draft.**

| Rule | Catches |
|---|---|
| `NUMBER_NOT_IN_FACTS` | any digit run not on the sheet: prices, amounts, made-up durations or counts |
| `TIME_NOT_IN_FACTS` | 24-hour (`15:30`, `15h30`) and 12-hour (`3 pm`) times not on the sheet |
| `REFERENCE_NOT_IN_FACTS` | codes like `CNF-HTL-…` that the sheet does not contain |
| `MONEY_OR_COMPENSATION` | currency symbols and codes; refund, voucher and compensation words in all five languages |
| `CONTACT_DETAILS` | links, email addresses, phone numbers (a phishing pattern, and never in the facts) |
| `CONTRADICTS_OUTCOME` | "you have been rebooked" and similar, per language, when the outcome is not REBOOKED |
| `MISSING_NEW_ARRANGEMENT` | a REBOOKED message that does not name every new hotel, tour, guide or coach |
| `MISSING_CUSTOMER_NAME` | a message that does not address the customer by name |
| `LENGTH` | empty fields, or text too long for the channel |

Digits inside reference codes do not count as numbers: a test caught the 5 in
`CNF-TOR-3B8N5V2C6L` letting "5 hours late" through. One violation is enough to drop the draft.
The violations are stored and published with the message, and counted by rule in metrics and in
`/api/v1/communications/stats`, so prompt work can target the rule the model breaks most.

An LLM-as-judge check was not chosen as the gate: it costs a second call, adds seconds, and is
itself non-deterministic. It could be added later as an extra signal, not instead of these rules.

**4. The template is a first-class output, not an error path.** It renders every status in en,
es, de, fr and it (other languages fall back to English), copies values from the sheet in the
same format, and is checked by the same guardrails: a parameterised test renders every status in
every language and asserts zero violations. A message records `generationMode`,
`fallbackReason` (`LLM_DISABLED`, `CIRCUIT_OPEN`, `TIMEOUT`, `LLM_ERROR`, `UNPARSEABLE_OUTPUT`,
`GUARDRAIL_VIOLATION`) and the model that was tried.

**5. Risk flags come from code.** `TRIP_STILL_AFFECTED`, `ORIGINAL_RESERVATIONS_UNCERTAIN`,
`ITEM_CANCELLED_WITHOUT_REPLACEMENT`, `NEW_TIME_DIFFERS` and `CRITICAL_SEVERITY` decide what an agent
looks at first, so the same outcome always gets the same flags, whoever wrote the prose.

**6. Structured output through the prompt, parsed and validated by us.** Spring AI's
`BeanOutputConverter` puts the JSON Schema of `LlmDraft` into the prompt and parses the answer.
This works the same for every provider. Spring AI 1.1 exposes only Anthropic's deprecated
`output_format` field, so provider-native structured output was not used. Prose, a refusal or an
empty answer becomes `UNPARSEABLE_OUTPUT`, and the template is sent.

**7. Timeout and circuit breaker in the application service, the same for every provider.** The
LLM call runs on a virtual thread with a 30 s budget. A Resilience4j breaker (50 % failures over
20 calls, at least 5) skips the LLM for 30 s after an outage, so a storm during a provider outage
gets instant templates instead of 30 s waits. Spring AI's own retry is cut from 10 attempts to 2,
and never retries a 4xx. An unparseable answer counts as a success for the breaker: the provider
is up, the prompt needs work.

**8. Claude Opus 5.5 compatibility.** Spring AI 1.1 sends `temperature: 0.8` and
`max_tokens: 500` by default. Opus 5.5 rejects sampling parameters with HTTP 400, and 500 tokens
cannot hold adaptive thinking plus the JSON. A `BeanPostProcessor` clears temperature, top_p and
top_k on the bound Anthropic options (a blank YAML value does not reliably reset a bound
`Double`), and `max-tokens` is 16000. `thinking` is not sent, so the model's adaptive default
applies. Opus 5.5 returns a thinking block before the text, which Spring AI maps to a separate
generation; the adapter reads only answer generations. `AnthropicWireTest` runs the real
auto-configured client against a local stub of the Messages API and checks all of this on the
wire, including a negative control that shows `temperature` is sent without the fix.

**9. One message per outcome: store, then publish.** `communication.outcome_id` is unique. A
redelivered outcome finds its row and the stored message is published again: the LLM is never
called twice for one outcome, and the customer never gets two different wordings. Two instances
racing on one outcome both send the winner's row. The row is written before the publish, so a
failed publish is retried with the same message. Delivery to `comms.generated` is at least once
with a deterministic `messageId` (`UUIDv3("comms:" + outcomeId)`) for consumers to de-duplicate.
Kafka transactions would not make this exactly-once: the expensive side effect is the LLM call,
which no Kafka transaction covers. Redis is not used: one primary-key lookup per outcome is not
a hot path.

**10. Small polls.** `max.poll.records` is 20 and `max.poll.interval.ms` 15 minutes, so a poll
whose every call runs to the 30 s timeout still finishes in time. Offsets commit per poll.

**11. No message when nothing needs to change.** `NO_ACTION_NEEDED` outcomes are skipped
(`skip-no-action-needed`).

**12. Contract change.** `CommunicationGenerated` gains an optional `fallbackReason` (a string, not
an enum, so a new reason never breaks an older consumer). BACKWARD compatible; baseline refreshed.

## Consequences

- With `none`, the whole system works offline and every message is correct, if plain.
- With an LLM, a message takes seconds, not milliseconds. Six listener threads write about 36 to
  70 messages a minute at 5 to 10 s a call. A storm builds a backlog that drains over minutes;
  rebooking itself is unaffected. More partitions' worth of consumers, or the Message Batches API
  for non-urgent outcomes, would raise this.
- Customer names and itineraries go to the LLM provider. Contact details never do: they are not
  on any topic. `ollama` keeps everything on your own hardware.
- Known gaps, by design of cheap rules: numbers written as words ("five hours") pass the number
  rule; the reply language is not verified; a made-up claim with no digits and no listed word (for
  example "a free upgrade" phrased without "free of charge") can pass. The prompt rules out each of
  these, and the stored violations show where to tighten next.
