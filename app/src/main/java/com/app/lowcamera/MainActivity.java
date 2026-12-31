package com.app.lowcamera;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.util.Size;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Timer;
import java.util.TimerTask;

import android.util.Range;

public class MainActivity extends AppCompatActivity {
    private static final String TAG = "LowResVideoRecorder";
    private static final int REQUEST_CAMERA_PERMISSION = 200;
    private static final int SEGMENT_DURATION_MS = 300000; // 300 seconds (5 minutes)
    
    private Button recordButton;
    
    private CameraDevice cameraDevice;
    private CameraCaptureSession cameraCaptureSession;
    private CaptureRequest.Builder captureRequestBuilder;
    private MediaRecorder mediaRecorder;
    
    private String cameraId;
    private Size videoSize;
    private HandlerThread backgroundThread;
    private Handler backgroundHandler;
    
    private boolean isRecording = false;
    private File currentVideoFile;
    private List<File> recordedSegments = new ArrayList<>();
    private Timer segmentTimer;
    private File finalVideoFile;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        
        recordButton = findViewById(R.id.recordButton);
        
        // Create the app's external storage directory if it doesn't exist
        createAppExternalStorageDir();
        
        recordButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isRecording) {
                    stopRecording();
                } else {
                    startRecording();
                }
            }
        });
        
        // Check and request permissions
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.CAMERA, Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_CAMERA_PERMISSION);
        } else {
            startBackgroundThread();
        }

        // Do not fade out screen after some time
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    
    private File createAppExternalStorageDir() {
        // Create directory in Android/data/package_name/files
        File dir = new File(getExternalFilesDir(null), "videos");
        if (!dir.exists()) {
            if (!dir.mkdirs()) {
                Log.e(TAG, "Failed to create directory: " + dir.getAbsolutePath());
            }
        }
        
        // Create temp directory for segments
        File tempDir = new File(getExternalFilesDir(null), "temp");
        if (!tempDir.exists()) {
            if (!tempDir.mkdirs()) {
                Log.e(TAG, "Failed to create temp directory: " + tempDir.getAbsolutePath());
            }
        }
        
        return dir;
    }

    private void openCamera() {
        CameraManager manager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        try {
            // Get back camera
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics characteristics = manager.getCameraCharacteristics(id);
                Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    cameraId = id;
                    break;
                }
            }
            
            if (cameraId == null) {
                Toast.makeText(this, "Back camera not found", Toast.LENGTH_SHORT).show();
                return;
            }
            
            // Check permissions
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            
            // Set video size to low resolution (176x144 is typically the lowest)
            videoSize = new Size(176, 144);
            
            // Open camera
            manager.openCamera(cameraId, stateCallback, backgroundHandler);
        } catch (CameraAccessException e) {
            Log.e(TAG, "Cannot access camera: " + e.getMessage());
        }
    }

    private final CameraDevice.StateCallback stateCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(@NonNull CameraDevice camera) {
            cameraDevice = camera;
            // No preview session needed
        }

        @Override
        public void onDisconnected(@NonNull CameraDevice camera) {
            cameraDevice.close();
            cameraDevice = null;
        }

        @Override
        public void onError(@NonNull CameraDevice camera, int error) {
            cameraDevice.close();
            cameraDevice = null;
        }
    };

    private void setupMediaRecorder() throws IOException {
        mediaRecorder = new MediaRecorder();
        
        // Set video source
        mediaRecorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        
        // Set output format
        mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        
        // Create file in temp directory
        File tempDir = new File(getExternalFilesDir(null), "temp");
        currentVideoFile = new File(tempDir, "segment_" + System.currentTimeMillis() + ".mp4");
        mediaRecorder.setOutputFile(currentVideoFile.getAbsolutePath());
        
        // Set video encoder
        mediaRecorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        
        // Set low resolution
        mediaRecorder.setVideoSize(videoSize.getWidth(), videoSize.getHeight());
        
        // Set low frame rate (10 fps)
        mediaRecorder.setVideoFrameRate(2);
        
        // Set low bitrate for small file size (50Kbps)
        mediaRecorder.setVideoEncodingBitRate(80000);
        
        // Set orientation to 90 degrees
        mediaRecorder.setOrientationHint(90);

        // Prepare recorder
        mediaRecorder.prepare();
    }

    private void startRecording() {
        if (cameraDevice == null) {
            openCamera();
            Toast.makeText(this, "Preparing camera...", Toast.LENGTH_SHORT).show();
            return;
        }
        
        try {
            // Clear previous segments list
            recordedSegments.clear();
            
            // Start the first segment
            startNewSegment();
            
            // Set recording flag
            isRecording = true;
            recordButton.setText("Stop");
            
            // Schedule segment changes
            scheduleSegmentChanges();
            
        } catch (Exception e) {
            Log.e(TAG, "Failed to start recording: " + e.getMessage());
            Toast.makeText(this, "Failed to start recording", Toast.LENGTH_SHORT).show();
        }
    }
    
    private void startNewSegment() {
        try {
            closePreviewSession();
            setupMediaRecorder();
            
            // Create surfaces for recording
            List<Surface> surfaces = new ArrayList<>();
            Surface recorderSurface = mediaRecorder.getSurface();
            surfaces.add(recorderSurface);
            
            // Create capture request for recording
            captureRequestBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            captureRequestBuilder.addTarget(recorderSurface);

            // Autofocus off
            captureRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);

            // // Apply grayscale effect
            // captureRequestBuilder.set(CaptureRequest.CONTROL_EFFECT_MODE, CameraMetadata.CONTROL_EFFECT_MODE_MONO);

            // 2 - 2 range frames per second
            captureRequestBuilder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new Range<>(2, 2));
            
            // Start capture session
            cameraDevice.createCaptureSession(surfaces, new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(@NonNull CameraCaptureSession session) {
                    cameraCaptureSession = session;
                    try {
                        cameraCaptureSession.setRepeatingRequest(captureRequestBuilder.build(), null, backgroundHandler);
                        mediaRecorder.start();
                    } catch (CameraAccessException e) {
                        Log.e(TAG, "Failed to start recording segment: " + e.getMessage());
                    }
                }

                @Override
                public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                    Toast.makeText(MainActivity.this, "Failed to configure camera for recording", Toast.LENGTH_SHORT).show();
                }
            }, backgroundHandler);
        } catch (CameraAccessException | IOException e) {
            Log.e(TAG, "Failed to setup segment recording: " + e.getMessage());
        }
    }
    
    private void scheduleSegmentChanges() {
        segmentTimer = new Timer();
        segmentTimer.scheduleAtFixedRate(new TimerTask() {
            @Override
            public void run() {
                if (isRecording) {
                    switchToNextSegment();
                }
            }
        }, SEGMENT_DURATION_MS, SEGMENT_DURATION_MS);
    }
    
    private void switchToNextSegment() {
        runOnUiThread(() -> {
            try {
                // Stop current recorder
                if (mediaRecorder != null) {
                    mediaRecorder.stop();
                    mediaRecorder.reset();
                    mediaRecorder.release();
                    mediaRecorder = null;
                }
                
                // Add current file to segments list
                if (currentVideoFile != null && currentVideoFile.exists() && currentVideoFile.length() > 0) {
                    recordedSegments.add(currentVideoFile);
                    Log.d(TAG, "Added segment: " + currentVideoFile.getName() + " (" + recordedSegments.size() + " total)");
                }
                
                // Start new segment if still recording
                if (isRecording) {
                    startNewSegment();
                }
            } catch (Exception e) {
                Log.e(TAG, "Error switching segments: " + e.getMessage());
            }
        });
    }

    private void stopRecording() {
        isRecording = false;
        recordButton.setText("Record");
        
        // Cancel segment timer
        if (segmentTimer != null) {
            segmentTimer.cancel();
            segmentTimer = null;
        }
        
        // Stop current recorder
        if (mediaRecorder != null) {
            try {
                mediaRecorder.stop();
                mediaRecorder.reset();
                mediaRecorder.release();
            } catch (Exception e) {
                Log.e(TAG, "Error stopping media recorder: " + e.getMessage());
            } finally {
                mediaRecorder = null;
            }
        }
        
        // Add final segment to list
        if (currentVideoFile != null && currentVideoFile.exists() && currentVideoFile.length() > 0) {
            recordedSegments.add(currentVideoFile);
        }
        
        // Combine all segments
        if (!recordedSegments.isEmpty()) {
            Toast.makeText(this, "Processing video...", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                try {
                    File videoDir = new File(getExternalFilesDir(null), "videos");
                    finalVideoFile = new File(videoDir, "video_" + System.currentTimeMillis() + ".mp4");
                    
                    // Use improved combining method
                    combineVideoSegmentsImproved(recordedSegments, finalVideoFile);
                                        
                    runOnUiThread(() -> {
                        Toast.makeText(MainActivity.this, "Video saved: " + finalVideoFile.getAbsolutePath(), Toast.LENGTH_SHORT).show();
                    });
                } catch (Exception e) {
                    Log.e(TAG, "Error combining video segments: " + e.getMessage(), e);
                    runOnUiThread(() -> {
                        Toast.makeText(MainActivity.this, "Error combining videos: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                    });
                }
            }).start();
        }
        
        closeCamera();
    }
    
    private void combineVideoSegmentsImproved(List<File> segments, File outputFile) throws IOException {
        if (segments.isEmpty()) return;
        
        // If only one segment, just rename it
        if (segments.size() == 1) {
            segments.get(0).renameTo(outputFile);
            return;
        }
        
        MediaMuxer mediaMuxer = new MediaMuxer(outputFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

        // Set orientation to 90 degrees
        mediaMuxer.setOrientationHint(90);

        boolean muxerStarted = false;
        int muxerTrackIndex = -1;
        
        // Track the max presentation time to adjust subsequent segments
        long maxPresentationTimeUs = 0;
        
        // For each input video file
        for (int i = 0; i < segments.size(); i++) {
            File segment = segments.get(i);
            Log.d(TAG, "Processing segment " + (i+1) + "/" + segments.size() + ": " + segment.getName());
            
            MediaExtractor extractor = new MediaExtractor();
            extractor.setDataSource(segment.getAbsolutePath());
            
            // Get the video track
            int videoTrackIndex = -1;
            MediaFormat format = null;
            
            for (int j = 0; j < extractor.getTrackCount(); j++) {
                format = extractor.getTrackFormat(j);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/")) {
                    videoTrackIndex = j;
                    break;
                }
            }
            
            if (videoTrackIndex < 0 || format == null) {
                Log.w(TAG, "No video track found in segment: " + segment.getName());
                extractor.release();
                continue;
            }
            
            // Select the video track
            extractor.selectTrack(videoTrackIndex);
            
            // Set bitrate and frame rate (does not work)
            format.setInteger(MediaFormat.KEY_BIT_RATE, 80000);
            format.setInteger(MediaFormat.KEY_FRAME_RATE, 2);

            // Add the track to the muxer (only for the first valid segment)
            if (!muxerStarted) {
                muxerTrackIndex = mediaMuxer.addTrack(format);
                mediaMuxer.start();
                muxerStarted = true;
            }
            
            // Read and write samples
            ByteBuffer buffer = ByteBuffer.allocate(1024 * 1024);
            MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
            
            // Adjust timestamps for segments after the first one
            long timeOffsetUs = maxPresentationTimeUs;
            long segmentMaxTimeUs = 0;
            
            while (true) {
                int sampleSize = extractor.readSampleData(buffer, 0);
                if (sampleSize < 0) {
                    break;
                }
                
                long sampleTime = extractor.getSampleTime();
                
                // Keep track of the max time in this segment
                if (sampleTime > segmentMaxTimeUs) {
                    segmentMaxTimeUs = sampleTime;
                }
                
                // Adjust timestamp for segments after the first
                if (i > 0) {
                    sampleTime += timeOffsetUs;
                }
                
                bufferInfo.offset = 0;
                bufferInfo.size = sampleSize;
                bufferInfo.presentationTimeUs = sampleTime;
                bufferInfo.flags = extractor.getSampleFlags();
                
                try {
                    mediaMuxer.writeSampleData(muxerTrackIndex, buffer, bufferInfo);
                } catch (Exception e) {
                    Log.e(TAG, "Error writing sample: " + e.getMessage());
                }
                
                extractor.advance();
            }
            
            // Update the max presentation time for the next segment
            if (i == 0 || (timeOffsetUs + segmentMaxTimeUs) > maxPresentationTimeUs) {
                maxPresentationTimeUs = timeOffsetUs + segmentMaxTimeUs;
            }
            
            extractor.release();
            Log.d(TAG, "Segment " + (i+1) + " processed, max time: " + maxPresentationTimeUs + "us");
        }
        
        if (muxerStarted) {
            try {
                mediaMuxer.stop();
            } catch (Exception e) {
                Log.e(TAG, "Error stopping muxer: " + e.getMessage());
            }
            mediaMuxer.release();
            Log.d(TAG, "Video muxing completed, total duration: " + (maxPresentationTimeUs / 1000000) + " seconds");
        } else {
            throw new IOException("No valid video tracks found in any segment");
        }
    }

    // Alternative method using MP4Parser library if available
    private void combineVideoSegmentsWithMp4Parser(List<File> segments, File outputFile) {
        Toast.makeText(this, "Using MediaMuxer for combining videos", Toast.LENGTH_SHORT).show();
    }

    private void closePreviewSession() {
        if (cameraCaptureSession != null) {
            cameraCaptureSession.close();
            cameraCaptureSession = null;
        }
    }

    private void startBackgroundThread() {
        backgroundThread = new HandlerThread("CameraBackground");
        backgroundThread.start();
        backgroundHandler = new Handler(backgroundThread.getLooper());
        openCamera();
    }

    private void stopBackgroundThread() {
        if (backgroundThread != null) {
            backgroundThread.quitSafely();
            try {
                backgroundThread.join();
                backgroundThread = null;
                backgroundHandler = null;
            } catch (InterruptedException e) {
                Log.e(TAG, "Failed to stop background thread: " + e.getMessage());
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (backgroundThread == null) {
            startBackgroundThread();
        }
    }

    @Override
    protected void onPause() {
        if (isRecording) {
            stopRecording();
        }
        closeCamera();
        stopBackgroundThread();
        super.onPause();
    }

    private void closeCamera() {
        closePreviewSession();
        if (cameraDevice != null) {
            cameraDevice.close();
            cameraDevice = null;
        }
        if (mediaRecorder != null) {
            mediaRecorder.release();
            mediaRecorder = null;
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_CAMERA_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED
                    && grantResults[1] == PackageManager.PERMISSION_GRANTED) {
                startBackgroundThread();
            } else {
                Toast.makeText(this, "Permissions not granted", Toast.LENGTH_SHORT).show();
                finish();
            }
        }
    }
        
    @Override
    protected void onDestroy() {
        super.onDestroy();
    }
}
