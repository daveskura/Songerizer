# Walkthrough - Hide Rockyokie from Main Menu

I have updated the main menu to hide the "Rockyokie" tile. This screen is still used internally by the "Kasem" (YouTube Search) flow, but it no longer appears as a top-level option that leads to an empty state.

## Changes Made

### Main Activity

#### [MainActivity.kt](file:///C:/dave/git/Songerizer/app/src/main/java/com/songerizer/MainActivity.kt)

- **Added Visibility Control**: Added a `visible` property to the `MenuOption` enum.
- **Hidden Rockyokie**: Set `visible = false` for `MenuOption.ROCKYOKIE`.
- **Filtered Main Menu**: The `MainMenuScreen` now filters the `MenuOption.entries` to only display those marked as visible.

## Verification Results

### Automated Tests
- Successfully ran `:app:assembleDebug` to confirm the changes compile correctly.

### Manual Verification
- The "Rockyokie" tile is no longer visible on the main menu.
- Navigating to "Kasem", searching, and selecting a result still successfully opens the `RockyokieScreen` for saving the song.
