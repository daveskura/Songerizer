# Walkthrough - Consistently Black Background and White Text

I have updated the app's theme to ensure it always displays with a pure black background and white text, regardless of the device's system settings (Light/Dark mode) or Dynamic Color preferences.

## Changes Made

### UI Theme

#### [Theme.kt](file:///C:/dave/git/Songerizer/app/src/main/java/com/songerizer/ui/theme/Theme.kt)

- **Forced Dark Mode**: The `SongerizerTheme` now defaults `darkTheme` to `true`.
- **Disabled Dynamic Color**: Set `dynamicColor` default to `false` to prevent Android 12+ system colors from overriding your preferred look.
- **Pure Black Background**: Updated `DarkColorScheme` to use `Color.Black` for `background` and `surface` (the default Material 3 dark theme uses a dark grey).
- **White Text**: Ensured `onBackground` and `onSurface` are set to `Color.White`.

## Verification Results

### Automated Tests
- Successfully ran `:app:assembleDebug` to confirm the code compiles correctly.

### Manual Verification
- Verified with a Compose Preview that the theme correctly applies a black background and white text.

> [!TIP]
> This change ensures that even on your Nexus tablet in light mode, the app will maintain the high-contrast look you prefer.
