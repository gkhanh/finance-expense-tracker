# Defend the decisions

An interviewer attacks the decision, not the code. For each: the attack, a short answer, and **when the other
option is right**. The third column matters most, because it shows judgement. Details are in the
[decision records](../adr/README.md).

## Shape
| Attack | Answer | The other option is right when |
|---|---|---|
| **001** Why not one service per noun: wallet, ledger, transfer? | A transfer must change all three or none. Split, it needs a saga, and for a moment money is in neither wallet | Teams are large and the parts need no common transaction |
| **001** Then why not one single application? | Hashing passwords would slow down payments, a mail problem would reach them, and credentials would live next to money | Honestly: for one person, one application is easier. I separated along three real reasons, and the rest stays together |
| **002** Why not MongoDB, as before? | The rules are about several rows at once: locks, `CHECK`, unique keys, triggers. Postgres enforces them even if my code is wrong | Documents that are read and written as a whole |
| **011** Why modules inside one service? | Borders without network calls. A test fails if a module touches another's internals | The module needs its own release rhythm or scaling. Then the border is already there |
| **007** Why plain SQL and not JPA? | The rule is in the `WHERE` of one `UPDATE`. With "load, check, save" there is a gap between the check and the save | Many simple screens over many tables |

## Money
| Attack | Answer | The other option is right when |
|---|---|---|
| **008** Why is a balance column not enough? | It says how much, not why. With entries that sum to zero, every đồng can be explained | Points in a game |
| **008** Why store the balance at all, then? | To check it without adding up the whole history, under a lock | Few entries per account |
| **009** Why lock? Optimistic versions are more modern | On a busy wallet most attempts would fail and retry. Waiting 5 ms is cheaper | Conflicts are rare and transactions are long, such as editing a document |
| **009** Can it deadlock? | Not between wallets: everyone takes the smaller id first, so nobody waits in a circle | – |
| **010** Why not keep idempotency keys in Redis? | Key and money must be saved together. Across two systems a crash can keep one and lose the other | The effect is not in the database and a rare repetition is harmless |

## Between systems
| Attack | Answer | The other option is right when |
|---|---|---|
| **004** Why not send to Kafka directly? | A crash between the commit and the send loses the event; send first, and a rollback makes it a lie | Losing one is acceptable, such as page views |
| **004** Polling is old-fashioned. Why not read the database log (Debezium)? | Another system to run, to save half a second | Many tables, many events, little delay |
| **012** The webhook has a signature. Why store event ids too? | The signature says who, not how often. The bank may send it twice | The action is naturally repeatable |
| **013** The bank timed out. Why not give the money back? | Maybe it paid. Then the customer has it twice. "Unknown" is not "failed" | The bank guarantees that a timeout means no. None does |
| **016** Why no compensation in the closing saga? | The only service that may refuse goes first. After it, nothing can fail for a business reason | Later steps can say no, such as booking a hotel after a flight |
| **014** Is a service for emails not too much? | It is the cheapest example of isolation: stop it, and transfers go on | One team, few emails: a job in the same application |
| **015** Why not repair differences automatically? | The program that repairs may be the one that is wrong. Money is corrected by a person, with an entry | Known, frequent, small differences with a clear rule |

## Sign-in
| Attack | Answer | The other option is right when |
|---|---|---|
| **005** Why RS256 and not one shared secret? | Who can check a token with a shared secret can also make one. Here only identity can | One application |
| **005** How do you log somebody out at once? | I cannot: an access token lives up to 15 minutes. The refresh token is revoked at once, and money needs a fresh code above a limit | Sessions on the server, if immediate logout is a must |
| **006** Why not `localStorage`? | Any script on the page can read it. A script cannot read an HttpOnly cookie | No cookies available, such as a mobile app |
| Build or buy? | I built it to learn. In a company I would use Keycloak or a service | – |

## Running it
| Attack | Answer | The other option is right when |
|---|---|---|
| **017** Why not Kubernetes? | One server, one person. It would be the largest part of the system | Many services and teams, several servers |
| **018** Losing a day is a lot for a bank | Yes. With real money: continuous archiving or RDS. I can say exactly what is lost and how it is found again | – |
| **019** The triggers already protect the ledger | The application owned the tables, so it could drop them. I tried it: it worked | – |
| **003** Why Gradle? | It was there, and works. No strong reason against Maven | A team that knows Maven |

## Questions without a decision record
- **"What would you do differently?"** Measure earlier. The load test found two faults, in Nginx and in the
  email job, that had been there for weeks. And test the restore as the application, not as the administrator.
- **"What was the hardest bug?"** Choose one from [the guide](../learning-guide.md#5-the-problems-we-met-and-why-it-is-built-this-way)
  that you can explain without notes. 43% of requests failed under load, and no Java code was wrong.
- **"What is the weakest part?"** One Postgres and one Kafka broker, migrations in the application's process,
  and a step-up check that counts single transfers, not their sum.
