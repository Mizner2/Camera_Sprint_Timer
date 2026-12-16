# Camera_Sprint_Timer
AI mobile app to track sprinter times using physical flags and single smartphone with camera

## Timing

Calibrate the start, finish, and any lap flags inside the red square, with their
left/right color boundary aligned to the center guide. Only colors sampled
inside that square are used. Use a distinct color pair for each timing point.
In 1 flag mode, start tracking to time flag crossings; a passage is recorded
when the flag disappears for a frame and reappears within 200 ms. The detector
scans three adjacent columns around the center guide and draws only boundary
runs at least 10 pixels long. While tracking, the live detector shows matching
flags and analyzer FPS, an End Tracking button is available, and matching
boundary rows are drawn over the preview. Lap and finish splits are shown in
the timing plot. 2 flag mode is not supported yet.
