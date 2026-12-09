# Dashboard morph fixes

This patch addresses the three reported dashboard issues in the Android/Jetpack Compose project.

1. **Continue card closing / last-card alignment**
   - Center the pager using the actual pager width rather than subtracting an extra 32 dp from the centering calculation.
   - Use equal spring parameters for the left/right and top/bottom edges while closing. Opening keeps its directional elastic behavior.

2. **Continue project-name badge appearing late**
   - Render the name capsule as part of `CardBody` itself, rather than as a one-off overlay passed only to the live pager card. The morph ghost and landed card now share the same content.

3. **Bottom auto-scroll / FAB flash**
   - Suppress staggered-grid item placement animations during the editor-close handoff and for three rendered frames after the page is removed.
   - Keep the FAB hidden during that short handoff window, then reveal it after the grid is stable.

4. **Portrait thumbnail corner flash**
   - Retain the last valid thumbnail corner radius while the pager temporarily unregisters/re-registers a card during reorder, rather than falling back to square corners for a frame.

## Validation

Source-level consistency checks passed. A full Android build could not be run in this environment because the archive does not include the Gradle wrapper JAR and no Gradle installation / Android SDK is available here. Runtime verification on the target Android device is still required.
