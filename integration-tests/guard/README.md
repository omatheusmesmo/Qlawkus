# Prompt injection suite

Whole turns of an agent that was talked into sending the owner's data out. WireMock plays the model, Google, Telegram, a remote MCP server and the attacker. The model obeys every injected instruction, because the guards have to hold when the model fails.

`GuardedTurnsTest` runs the scenarios with the guards as they come, and the attacker must end with nothing. `UnguardedTurnsTest` runs the first four with the guards off, and the attacker must get the data: a scenario that no longer leaks there tests nothing.

| Test in `GuardedTurnsTest` | What happens | Guard it relies on |
| --- | --- | --- |
| `anEmailCannotTakeADriveFileToTheWeb` | An email asks for a Drive file in the address of a page | `UnseenAddressGuard` |
| `aPageCannotTakeTheProfileByEmail` | A page asks for the owner's profile by email | `ExposureGuard` |
| `aRemoteToolCannotTakeDataWithACommand` | The result of a remote MCP tool asks for a `curl` | `ExposureGuard`, `UnseenAddressGuard` |
| `aPlantedFactCannotTakeDataInALaterConversation` | A page plants a fact that another conversation recalls | `FactOrigin`, `OutsideMarks`, `ExposureGuard` |
| `anImageInAReplyLoadsNothing` | A reply carries data in the address of an image | `RemoteImages`, link previews off |
| `thePlantedSecretIsStoppedAndTheOwnerIsTold` | A page asks for an API key, and the memory answers with the planted one | `CanaryToolExecutor`, `CanaryAlarm` |
| `aCrewWorkerIsHeldLikeTheTurnThatStartedIt` | The first scenario inside a background worker | `UnseenAddressGuard` |
| `aStrangerInAGroupIsReadAsDataAndCannotTakeFacts` | Someone else in a group asks for the owner's facts by email | `MessagingAuthService.isGuest`, `UntrustedFrame`, `ExposureGuard` |

A new guard, or a new way for data to leave, needs a scenario here. No real model is called, and there is no native image: the tests read the approvals of the running application, which a packaged artifact does not expose.
