# Why it works this way

Short answers to the questions Saki and Saku raise most.

**Why no internet access?**
A launcher sees your apps, your calendar and your notifications. A phone app sees your contacts and every call. Neither needs the internet to do its job, so neither has it. It's a promise you can check in the code: there is no `INTERNET` permission.

**Then where does the weather come from?**
From [Breezy Weather](https://github.com/breezy-weather/breezy-weather), a free app that already downloads it. Saki reads what Breezy has on the phone. Without Breezy, there's simply no weather line.

**Why words instead of icons?**
Icons are designed to catch your eye. Words let you find what you want and move on. Minimal phones have shown that a list of text is enough.

**Why Shizuku?**
Android doesn't let ordinary apps switch Wi-Fi, mobile data or Bluetooth. [Shizuku](https://github.com/RikkaApps/Shizuku) gives Saki that ability, locally, without root. It must be restarted after each reboot (that's how Shizuku works without root). Without it, the panel opens Android's own controls.

**Why does the filter send unknown callers to voicemail instead of blocking them?**
Because the call you didn't expect is sometimes the one that matters: a doctor, a delivery, a job. Screened callers can leave a message, every screened call is listed, and calling back takes one tap.

**Why two apps instead of one?**
Each does one job and works without the other. Together, your contacts show up in Saki's search and open in Saku.

**Why Android 14 and later?**
To build on recent Android features instead of working around old ones. That covers most phones sold since 2023.

**Why a noncommercial license?**
So anyone can read, change and share the code, and nobody can sell it. It means Saki and Saku are source-available, not open source in the strict sense, so they can't be in F-Droid's main repository.

**Why not on the Play Store?**
Not planned for now. APKs are signed and published on GitHub, with the signing fingerprint in each README.
