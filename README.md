# Camera_Sprint_Timer
AI mobile app to track sprinter times using physical flags and single smartphone with camera

## Timing

Calibrate the start, finish, and any lap flags inside the red square, with their
left/right color boundary aligned to the center guide. Only colors sampled
inside that square are used. Use a distinct color pair for each timing point.
In 1 flag mode, start tracking to time flag crossings; a passage is recorded
when the flag has been detected continuously for at least 300 ms, then
disappears and reappears within 200 ms. Detection is limited to a centered box
one-third of the preview width and height, outlined in red during tracking to
help aim the flag. The detector samples fewer rows and columns in this area to
reduce processing work, and skips analysis when neither tracking nor
calibration is active. Camera analysis requests a 864x1536 frame while the
preview remains full resolution. Color matching compensates for brightness
changes, and detected boundary runs must be between approximately 20
full-resolution pixels and one-quarter of the preview height. An End Tracking
button is available while tracking, and lap and finish splits are shown in the
timing plot. 2 flag mode is not supported yet.
