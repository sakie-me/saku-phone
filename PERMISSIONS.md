# Permissions

Saku has **no internet access**. Nothing it reads can leave your phone.

## Asked through an Android prompt

| Permission | What it's for | If you refuse |
|---|---|---|
| Default phone app (Android role) | Handle calls: call screen, incoming calls, also on the lock screen | Your previous phone app keeps handling calls |
| Contacts (read) | Your contact list and contact cards | Saku asks again on the contacts tab |
| Make calls | Call by tapping a number | The number opens in the system dialer |
| Notifications | Incoming call in full screen, and the ongoing call pill | Calls work, but incoming calls don't show full screen |

## Included with the default phone app role

| Permission | What it's for |
|---|---|
| Call log (read and write) | The RECENTS tab, and removing a call from history |
| Contacts (write) | Create, edit, favorite and delete contacts. Only when you ask, never in the background. Deleting always asks for confirmation |
| Phone state | Recognize your voicemail number |
| Blocked numbers | Block a number. Uses Android's shared block list |
| Call screening | The unknown caller filter. Android asks Saku, for each incoming call, whether it should ring. Saku answers on the phone, from your contacts and call log. Off until you turn it on |

## Granted automatically by Android

| Permission | What it's for |
|---|---|
| Full screen notification | Incoming call over the lock screen |
| Foreground service (phone call) | The call pill in the status bar, to get back to a call from any app |
| Wake lock | Turn the screen off when the phone is at your ear |

## What Android adds on its own

When you pick any app as the default phone app, Android announces it gets access to the camera, contacts, microphone, phone and SMS. Saku doesn't ask for these: Android grants them to every default phone app.

Saku doesn't use the camera. It doesn't read or send SMS itself: when you decline a call with a message, Android sends that text.
