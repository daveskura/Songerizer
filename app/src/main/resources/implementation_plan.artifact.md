# Implementation Plan - Force Dark Theme and Black Background

The user wants the app to have a "nice black background" with white and blue text, similar to how it looks on their phone, even on devices where it currently shows a white background (like their Nexus tablet in light mode).

## Proposed Changes

To achieve the desired look consistently across all devices, we will modify the `SongerizerTheme` to force dark mode and use a pure black background.

### UI Theme

#### [MODIFY] [Theme.kt](file:///C:/dave/git/Songerizer/app/src/main/java/com/songerizer/ui/theme/Theme.kt)

- Force `darkTheme = true` as the default value for the `SongerizerTheme` composable.
- Disable `dynamicColor` by default (`dynamicColor = false`) to prevent system colors from overriding the theme on Android 12+.
- Update `DarkColorScheme` to use `Color.Black` for `background` and `surface` to ensure a true black background.
- Update `onBackground` and `onSurface` to `Color.White` for consistent white text.

## Verification Plan

### Automated Tests
- None applicable for this UI change, but we will ensure the app still builds.

### Manual Verification
- Render the `GreetingPreview` in `MainActivity.kt` to verify it displays with a black background and white text.
- Deploy the app to a device or emulator to verify the theme change.
