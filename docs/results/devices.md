# Phones

**Status: not done.** No phone has been inspected or tested yet.

## Battery check first

Look at every phone before charging it. If it is swollen, bent, leaking or unusually hot, stop using it and take it to a battery recycling point.

## How to fill this in

With USB debugging on, these commands give most of the values:

```sh
adb shell getprop ro.product.model
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk
adb shell head -1 /proc/meminfo
adb shell df -h /data
```

Test the camera, microphone, motion sensor, Wi-Fi and charging by hand.

## Devices

| Model | Android (API) | Memory | Free storage | Battery condition | Camera | Mic | Motion | Wi-Fi | Charges | Job |
|---|---|---|---|---|---|---|---|---|---|---|
| | | | | | | | | | | |

`Job` is one of: camera, vibration sensor, viewer, unusable.

**Weakest usable phone (main test device):** not chosen yet
