# Interview pack

Read the [learning guide](../learning-guide.md) first. This folder is for the weeks before an interview,
when you understand the system and have to **explain** it.

| File | Practise |
|---|---|
| [whiteboard.md](whiteboard.md) | Draw and explain the system in 45 minutes, and in 2 |
| [defend-the-decisions.md](defend-the-decisions.md) | "Why not simply ...?" for every decision |
| [failure-drills.md](failure-drills.md) | Break the running system, predict what happens, then look |
| [rebuild-from-scratch.md](rebuild-from-scratch.md) | Build it again from an empty folder |

Every [learning note](../learn/) also ends with five questions and answers. Cover the answers.

## Three rules for the interview
1. **Say what you did not do.** "I never ran this on AWS, I rehearsed the deployment on my laptop" earns more
   trust than a vague answer. The list of limits is in the [guide](../learning-guide.md#8-what-is-not-finished-or-not-perfect).
2. **You built it with AI.** If asked, say so. Then show that you can explain any line, why it is there and
   what would break without it. That is what the drills and the rebuild are for.
3. **Answer with a failure, not with a technology.** Not "I used Kafka", but "if the mail server
   is down, transfers must still work, so ...".
