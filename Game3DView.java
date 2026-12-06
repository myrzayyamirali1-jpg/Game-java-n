package blood.forthe.country;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLUtils;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.Vibrator;
import java.io.InputStream;
import java.io.IOException;

/**
 * BLOOD FOR THE COUNTRY - Street combat prototype v1.4.0 - five weapons (AK-74, M4A1, AKM, bolt sniper, pistol) + gameplay pass: sound/haptics, hit zones + headshots, spread/recoil, enemy wind-up/flinch, kill rewards, fixed first-person arms
 * Android / Sketchware Pro / Java / OpenGL ES 2.0
 *
 * Expanded 10x-length urban route with five traversable cross-street junctions, fixed world-space road damage, stabilized first-person weapon, hold ADS, refined tactical gloves, weapon reload/swap, contact shadows, material lighting and impact particles.
 */
public class Game3DView extends FrameLayout {

    private static final boolean SHOW_FPS = true;
    /** Anti-lag: the 3D scene is drawn at this fraction of the screen size and scaled up (HUD stays sharp). 1.0 = full, 0.75 = good balance, 0.6 = fastest. */
    private static final float RENDER_SCALE = 0.75f;
    private boolean scaleApplied = false;
    private final GLSurfaceView glView;
    private final GameRenderer renderer;
    private final HudView hud;

    public Game3DView(Context context) {
        super(context);
        setFocusable(true);
        setFocusableInTouchMode(true);

        glView = new GLSurfaceView(context);
        glView.setEGLContextClientVersion(2);
        glView.setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        glView.setZOrderMediaOverlay(true);

        renderer = new GameRenderer(context);
        glView.setRenderer(renderer);
        glView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);

        glView.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v,int l,int t,int r,int b,int ol,int ot,int or,int ob) {
                int w=r-l, h=b-t;
                if(!scaleApplied && w>0 && h>0 && RENDER_SCALE<0.999f) {
                    scaleApplied=true;
                    glView.getHolder().setFixedSize(Math.max(320,(int)(w*RENDER_SCALE)),Math.max(180,(int)(h*RENDER_SCALE)));
                }
            }
        });
        addView(glView, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        hud = new HudView(context);
        addView(hud, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        glView.onResume();
    }

    @Override
    protected void onDetachedFromWindow() {
        glView.onPause();
        renderer.releaseAudio();
        super.onDetachedFromWindow();
    }

    private class HudView extends View {
        private final Paint p = new Paint(3);
        private final RectF r = new RectF();
        private float w, h, density;
        private int moveId = -1, lookId = -1, fireId = -1, aimId = -1;
        private float joyX, joyY, lookX, lookY, fireLookX, fireLookY;
        private boolean fireDown = false, aimDown = false;
        private long lastReloadTap = 0;

        HudView(Context c) {
            super(c);
            // (no software layer: it re-rasterised the whole screen on the CPU every frame)
            density = getResources().getDisplayMetrics().density;
            p.setTextAlign(Paint.Align.CENTER);
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            w = getWidth();
            h = getHeight();

            float cx = w * 0.5f, cy = h * 0.50f;
            boolean scopeUp = renderer.isScoped();
            if (scopeUp) {
                // Sniper scope: black mask with a circular view, crosshair and mil-dots.
                float sr = Math.min(w, h) * 0.46f;
                android.graphics.Path mask = new android.graphics.Path();
                mask.setFillType(android.graphics.Path.FillType.EVEN_ODD);
                mask.addRect(0, 0, w, h, android.graphics.Path.Direction.CW);
                mask.addCircle(cx, cy, sr, android.graphics.Path.Direction.CW);
                p.setStyle(Paint.Style.FILL);
                p.setColor(Color.BLACK);
                c.drawPath(mask, p);
                p.setColor(Color.argb(235, 12, 12, 12));
                p.setStrokeWidth(1.4f*density);
                c.drawLine(cx - sr, cy, cx + sr, cy, p);
                c.drawLine(cx, cy - sr, cx, cy + sr, p);
                p.setStrokeWidth(4.0f*density);
                c.drawLine(cx - sr, cy, cx - sr*0.30f, cy, p);
                c.drawLine(cx + sr*0.30f, cy, cx + sr, cy, p);
                c.drawLine(cx, cy + sr*0.30f, cx, cy + sr, p);
                for (int md = 1; md <= 4; md++) {
                    c.drawCircle(cx + md*sr*0.07f, cy, 1.6f*density, p);
                    c.drawCircle(cx - md*sr*0.07f, cy, 1.6f*density, p);
                    c.drawCircle(cx, cy + md*sr*0.07f, 1.6f*density, p);
                }
            }
            // Compact precision reticle; tightens while ADS is held.
            float reticle = renderer.aiming ? 5.0f : 13.0f;
            if (!scopeUp) {
                p.setColor(Color.argb(225, 235, 238, 220));
                p.setStrokeWidth((renderer.aiming ? 1.6f : 2.0f) * density);
                c.drawLine(cx - reticle*density, cy, cx - 2.5f*density, cy, p);
                c.drawLine(cx + 2.5f*density, cy, cx + reticle*density, cy, p);
                c.drawLine(cx, cy - reticle*density, cx, cy - 2.5f*density, p);
                c.drawLine(cx, cy + 2.5f*density, cx, cy + reticle*density, p);
                if(renderer.aiming) c.drawCircle(cx,cy,1.2f*density,p);
            }

            // ---- combat feedback: hit marker, kill text, ammo state, damage direction ----
            long nowH = System.nanoTime();
            if (nowH < renderer.hitMarkerUntil) {
                float k = Math.min(1f, (renderer.hitMarkerUntil - nowH) / 140000000f);
                int kind = renderer.hitMarkerKind;
                int al = (int)(255*k);
                p.setColor(kind == 2 ? Color.argb(al, 235, 45, 35) : kind == 1 ? Color.argb(al, 255, 205, 60) : Color.argb(al, 255, 255, 255));
                p.setStrokeWidth(2.4f*density);
                float m1 = 6*density, m2 = (13 + (1f-k)*5f)*density;
                c.drawLine(cx-m2, cy-m2, cx-m1, cy-m1, p);
                c.drawLine(cx+m1, cy-m1, cx+m2, cy-m2, p);
                c.drawLine(cx-m2, cy+m2, cx-m1, cy+m1, p);
                c.drawLine(cx+m1, cy+m1, cx+m2, cy+m2, p);
            }
            if (nowH < renderer.hurtUntil) {
                float k = Math.min(1f, (renderer.hurtUntil - nowH) / 1400000000f);
                float exH = renderer.hurtSrcX - renderer.playerX, ezH = renderer.hurtSrcZ - renderer.playerZ;
                float sYaw = (float)Math.sin(renderer.yaw), cYaw = (float)Math.cos(renderer.yaw);
                float fwd = exH*sYaw - ezH*cYaw;
                float rgt = exH*cYaw + ezH*sYaw;
                float deg = (float)Math.toDegrees(Math.atan2(rgt, fwd));
                c.save();
                c.rotate(deg, cx, cy);
                p.setColor(Color.argb((int)(220*k), 225, 35, 28));
                r.set(cx - 11*density, cy - 112*density, cx + 11*density, cy - 92*density);
                c.drawRoundRect(r, 5*density, 5*density, p);
                r.set(cx - 5*density, cy - 134*density, cx + 5*density, cy - 118*density);
                c.drawRoundRect(r, 4*density, 4*density, p);
                c.restore();
            }

            // Ammo panel
            float panelW = 112*density, panelH = 48*density;
            r.set(w - panelW - 16*density, 18*density, w - 16*density, 18*density + panelH);
            p.setColor(Color.argb(155, 8, 12, 15));
            c.drawRoundRect(r, 8*density, 8*density, p);
            p.setColor(renderer.ammo <= Math.max(1, GameRenderer.W_MAG[renderer.weaponIndex]/4) ? Color.rgb(255, 135, 95) : Color.WHITE);
            p.setTextSize(15*density);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText(renderer.ammo + " / " + renderer.reserve, r.centerX()+10*density, r.centerY()+5*density, p);
            iconBullet(c, r.left + 20*density, r.centerY(), 11*density, Color.argb(235, 255, 205, 110));

            // Player health bar
            float healthW = 166*density, healthH = 15*density;
            float hx = 16*density, hy = h - 27*density;
            r.set(hx, hy, hx + healthW, hy + healthH);
            p.setColor(Color.argb(175, 5, 8, 10));
            c.drawRoundRect(r, 5*density, 5*density, p);
            r.set(hx + 2*density, hy + 2*density,
                    hx + 2*density + (healthW - 4*density) * (renderer.playerHealth / 100f),
                    hy + healthH - 2*density);
            p.setColor(renderer.playerHealth > 35 ? Color.rgb(60, 190, 105) : Color.rgb(220, 55, 45));
            c.drawRoundRect(r, 3*density, 3*density, p);
            p.setColor(Color.WHITE);
            iconHeart(c, hx + 9*density, hy - 11*density, 8*density, renderer.playerHealth > 35 ? Color.rgb(235, 70, 80) : Color.rgb(255, 40, 30));
            if (renderer.damageFlash > 0.05f) {
                p.setColor(Color.argb((int)(renderer.damageFlash*95), 190, 20, 15));
                c.drawRect(0, 0, w, h, p);
            }
            if (renderer.gameOver) {
                p.setColor(Color.argb(220, 8, 8, 10));
                c.drawRect(0, 0, w, h, p);
                p.setColor(Color.WHITE);
                p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize(30*density);
                c.drawText(renderer.missionWon ? "MISSION COMPLETE" : "MISSION FAILED",
                        w*0.5f, h*0.46f, p);
                p.setTextSize(14*density);
                c.drawText(renderer.missionWon ? "ALL HOSTILES ELIMINATED" : "PLAYER DOWN",
                        w*0.5f, h*0.46f + 28*density, p);
            }

            // Left virtual joystick
            float jx = w * 0.19f, jy = h * 0.79f, jr = 58*density;
            p.setColor(Color.argb(65, 235, 240, 245));
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(jx, jy, jr, p);
            p.setColor(Color.argb(150, 235, 240, 245));
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2*density);
            c.drawCircle(jx, jy, jr, p);
            p.setStyle(Paint.Style.FILL);
            float knobX = moveId == -1 ? jx : joyX;
            float knobY = moveId == -1 ? jy : joyY;
            p.setColor(Color.argb(155, 225, 230, 235));
            c.drawCircle(knobX, knobY, 25*density, p);

            // Fire button
            float fx = w - 82*density, fy = h - 112*density;
            p.setColor(fireDown ? Color.argb(205, 190, 55, 42) : Color.argb(145, 190, 65, 52));
            c.drawCircle(fx, fy, 39*density, p);
            p.setColor(Color.WHITE);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2*density);
            c.drawCircle(fx, fy, 39*density, p);
            p.setStyle(Paint.Style.FILL);
            iconBullet(c, fx - 9*density, fy, 12*density, Color.WHITE);
            iconBullet(c, fx + 9*density, fy, 12*density, Color.WHITE);

            // Hold-to-aim button. The renderer eases the camera FOV and weapon into ADS.
            float ax = w - 82*density, ay = h - 204*density;
            p.setColor(aimDown ? Color.argb(220, 65, 115, 145) : Color.argb(150, 25, 42, 52));
            c.drawCircle(ax, ay, 31*density, p);
            p.setColor(Color.WHITE);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.8f*density);
            c.drawCircle(ax, ay, 31*density, p);
            p.setStyle(Paint.Style.FILL);
            iconAim(c, ax, ay, 14*density);

            // Reload button
            float rx = w - 174*density, ry = h - 64*density;
            p.setColor(Color.argb(145, 25, 35, 43));
            c.drawCircle(rx, ry, 27*density, p);
            iconReload(c, rx, ry, 13*density);

            float sx = w - 260*density, sy = h - 64*density;
            p.setColor(Color.argb(145, 25, 35, 43));
            c.drawCircle(sx, sy, 27*density, p);
            iconSwap(c, sx, sy, 13*density);
            for (int wi=0; wi<GameRenderer.W_COUNT; wi++) {
                p.setColor(wi==renderer.weaponIndex ? Color.WHITE : Color.argb(110,255,255,255));
                c.drawCircle(sx + (wi-(GameRenderer.W_COUNT-1)*0.5f)*13*density, sy - 38*density, (wi==renderer.weaponIndex?4.2f:3f)*density, p);
            }

            // FPS / triangle counter (set SHOW_FPS=false to hide)
            if(SHOW_FPS) {
                p.setTextAlign(Paint.Align.LEFT); p.setTextSize(13*density);
                p.setColor(Color.argb(255,255,230,60));
                c.drawText("FPS "+(int)(renderer.fpsShown+0.5f)+"   "+(renderer.trisShown/1000)+"k tri   worst "+(int)renderer.worstMs+"ms  slow "+renderer.slowFrames+"  upd "+(int)renderer.updMs+"  cpu "+(int)renderer.cpuMs+"  gc "+renderer.gcCount, 26*density, 24*density, p);
                c.drawText("road "+(renderer.stRoad/1000)+"k  props "+(renderer.stProps/1000)+"k  bld "+(renderer.stBld/1000)+"k  back "+(renderer.stBack/1000)+"k  enemy "+(renderer.stEnemy/1000)+"k", 26*density, 42*density, p);
                p.setTextAlign(Paint.Align.CENTER);
            }

            postInvalidateOnAnimation();
        }

        private final Path ip = new Path();

        private void iconBullet(Canvas c, float cx, float cy, float h, int col) {
            float w = h*0.42f;
            p.setStyle(Paint.Style.FILL);
            p.setColor(col);
            r.set(cx - w*0.5f, cy - h*0.05f, cx + w*0.5f, cy + h*0.5f);
            c.drawRoundRect(r, w*0.12f, w*0.12f, p);
            ip.reset();
            ip.moveTo(cx - w*0.5f, cy - h*0.1f);
            ip.lineTo(cx - w*0.35f, cy - h*0.38f);
            ip.lineTo(cx, cy - h*0.55f);
            ip.lineTo(cx + w*0.35f, cy - h*0.38f);
            ip.lineTo(cx + w*0.5f, cy - h*0.1f);
            ip.close();
            c.drawPath(ip, p);
            p.setColor(Color.argb(140, 0, 0, 0));
            c.drawRect(cx - w*0.5f, cy - h*0.04f, cx + w*0.5f, cy + h*0.0f, p);
        }

        private void iconAim(Canvas c, float cx, float cy, float s) {
            p.setColor(Color.WHITE);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.8f*density);
            c.drawCircle(cx, cy, s*0.78f, p);
            c.drawLine(cx - s*1.15f, cy, cx - s*0.35f, cy, p);
            c.drawLine(cx + s*0.35f, cy, cx + s*1.15f, cy, p);
            c.drawLine(cx, cy - s*1.15f, cx, cy - s*0.35f, p);
            c.drawLine(cx, cy + s*0.35f, cx, cy + s*1.15f, p);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(cx, cy, 1.8f*density, p);
        }

        private void iconReload(Canvas c, float cx, float cy, float s) {
            p.setColor(Color.WHITE);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.2f*density);
            r.set(cx - s, cy - s, cx + s, cy + s);
            c.drawArc(r, -40f, 290f, false, p);
            p.setStyle(Paint.Style.FILL);
            float ax = cx + s*0.77f, ay = cy - s*0.64f;
            ip.reset();
            ip.moveTo(ax - s*0.35f, ay - s*0.55f);
            ip.lineTo(ax + s*0.55f, ay - s*0.05f);
            ip.lineTo(ax - s*0.15f, ay + s*0.35f);
            ip.close();
            c.drawPath(ip, p);
            r.set(cx - s*0.26f, cy - s*0.42f, cx + s*0.26f, cy + s*0.42f);
            c.drawRoundRect(r, s*0.08f, s*0.08f, p);
        }

        private void iconSwap(Canvas c, float cx, float cy, float s) {
            p.setColor(Color.WHITE);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.2f*density);
            c.drawLine(cx - s, cy - s*0.38f, cx + s*0.55f, cy - s*0.38f, p);
            c.drawLine(cx + s, cy + s*0.38f, cx - s*0.55f, cy + s*0.38f, p);
            p.setStyle(Paint.Style.FILL);
            ip.reset();
            ip.moveTo(cx + s*0.45f, cy - s*0.82f); ip.lineTo(cx + s*1.05f, cy - s*0.38f); ip.lineTo(cx + s*0.45f, cy + s*0.06f); ip.close();
            c.drawPath(ip, p);
            ip.reset();
            ip.moveTo(cx - s*0.45f, cy + s*0.82f); ip.lineTo(cx - s*1.05f, cy + s*0.38f); ip.lineTo(cx - s*0.45f, cy - s*0.06f); ip.close();
            c.drawPath(ip, p);
        }

        private void iconHeart(Canvas c, float cx, float cy, float s, int col) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(col);
            c.drawCircle(cx - s*0.5f, cy - s*0.25f, s*0.58f, p);
            c.drawCircle(cx + s*0.5f, cy - s*0.25f, s*0.58f, p);
            ip.reset();
            ip.moveTo(cx - s*1.04f, cy - s*0.05f);
            ip.lineTo(cx + s*1.04f, cy - s*0.05f);
            ip.lineTo(cx, cy + s*1.0f);
            ip.close();
            c.drawPath(ip, p);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int action = e.getActionMasked();
            int index = e.getActionIndex();
            int id = e.getPointerId(index);
            float x = e.getX(index), y = e.getY(index);
            float d = density;
            float fx = w - 82*d, fy = h - 112*d;
            float ax = w - 82*d, ay = h - 204*d;
            float rx = w - 174*d, ry = h - 64*d;
            float sx = w - 260*d, sy = h - 64*d;

            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                if (distance(x, y, ax, ay) < 43*d) {
                    aimId = id;
                    aimDown = true;
                    renderer.setAim(true);
                } else if (distance(x, y, fx, fy) < 52*d) {
                    fireId = id;
                    fireLookX = x; fireLookY = y;
                    fireDown = true;
                    renderer.setFire(true);
                } else if (distance(x, y, rx, ry) < 42*d) {
                    long now = System.currentTimeMillis();
                    if (now - lastReloadTap > 350) {
                        renderer.reload();
                        lastReloadTap = now;
                    }
                } else if (distance(x, y, sx, sy) < 42*d) {
                    renderer.swapWeapon();
                } else if (x < w * 0.42f && y > h * 0.53f && moveId == -1) {
                    moveId = id;
                    joyX = x; joyY = y;
                    updateJoystick(x, y);
                } else if (lookId == -1) {
                    lookId = id;
                    lookX = x; lookY = y;
                }
                invalidate();
                return true;
            }

            if (action == MotionEvent.ACTION_MOVE) {
                for (int i = 0; i < e.getPointerCount(); i++) {
                    int pid = e.getPointerId(i);
                    float px = e.getX(i), py = e.getY(i);
                    if (pid == moveId) {
                        joyX = px; joyY = py;
                        updateJoystick(px, py);
                    } else if (pid == lookId) {
                        renderer.addLook(px - lookX, py - lookY);
                        lookX = px; lookY = py;
                    } else if (pid == fireId) {
                        // Dragging the fire button also controls camera aim.
                        renderer.addLook(px - fireLookX, py - fireLookY);
                        fireLookX = px; fireLookY = py;
                    }
                }
                return true;
            }

            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                if (id == moveId || action == MotionEvent.ACTION_CANCEL) {
                    moveId = -1;
                    renderer.setMove(0, 0);
                }
                if (id == lookId || action == MotionEvent.ACTION_CANCEL) lookId = -1;
                if (id == aimId || action == MotionEvent.ACTION_CANCEL) {
                    aimId = -1;
                    aimDown = false;
                    renderer.setAim(false);
                }
                if (id == fireId || action == MotionEvent.ACTION_CANCEL) {
                    fireId = -1;
                    fireDown = false;
                    renderer.setFire(false);
                }
                invalidate();
                return true;
            }
            return true;
        }

        private void updateJoystick(float x, float y) {
            float cx = w * 0.19f, cy = h * 0.79f, radius = 58*density;
            float dx = (x-cx)/radius, dy = (y-cy)/radius;
            float len = (float)Math.sqrt(dx*dx+dy*dy);
            if (len > 1f) { dx/=len; dy/=len; }
            renderer.setMove(dx, dy);
        }

        private float distance(float x1,float y1,float x2,float y2) {
            float dx=x1-x2, dy=y1-y2;
            return (float)Math.sqrt(dx*dx+dy*dy);
        }
    }

    private static class GameRenderer implements GLSurfaceView.Renderer {
        private final float[] projection = new float[16];
        private final float[] view = new float[16];
        private final float[] vp = new float[16];
        private final float[] model = new float[16];
        private final float[] mvp = new float[16];
        private final float[] weaponMvp = new float[16];

        private FloatBuffer cubeBuffer, sphereBuffer;
        private int program, positionHandle, mvpHandle, colorHandle, uvHandle, textureHandle, useTextureHandle, uvScaleHandle;
        private int jointsHandle, weightsHandle, bonesHandle, skinningHandle;
        private final long[] enemyShootUntil = new long[16];
        private int fogStartHandle, fogEndHandle, fogColorHandle;
        private final Context context;
        private int texAsphalt, texSidewalk, texWallConcrete, texBrick, texDirt, texMetal, texVehicle, texGlass;
        private FloatBuffer ak74Buffer;
        private int ak74VertexCount=0;
        private int[] akGroupCount;
        private int normalHandle, useNormalHandle, colorAttrHandle, useVColorHandle, lightDirHandle;
        // steel, furniture, magazine, glove, sleeve (one colour per mesh group in ak74_fps_mesh.bin)
        private final float[][] akGroupColor = {
            {0.36f,0.37f,0.40f,1f},{0.50f,0.29f,0.14f,1f},{0.24f,0.25f,0.23f,1f},
            {0.20f,0.21f,0.19f,1f},{0.32f,0.36f,0.26f,1f}};
        private final float[] muzzlePos = new float[4];
        private final float[] muzzleLocal = {0f,0.125f,0.52f,1f};

        // ================= GAMEPLAY TUNING (edit freely) =================
        private static final long SHOT_INTERVAL_AUTO = 135000000L;   // ns between shots, AUTO
        private static final long SHOT_INTERVAL_SEMI = 190000000L;   // ns between shots, SEMI
        private static final int  DAMAGE_AUTO = 25;                  // body-shot damage, AUTO
        private static final int  DAMAGE_SEMI = 40;                  // body-shot damage, SEMI
        private static final float HEADSHOT_MULT = 2.0f;
        private static final int  AMMO_PER_KILL = 14;                // reserve ammo dropped by a dead enemy
        private static final int  RESERVE_MAX = 150;
        private static final int  HEAL_PER_KILL = 6;
        private static final int  REGEN_CAP = 60;                    // health regenerates up to this value
        private static final float REGEN_PER_SEC = 5f;
        private static final long REGEN_DELAY = 5000000000L;         // ns without damage before regen starts
        private static final long ENEMY_AIM_TIME = 300000000L;       // wind-up before an enemy shot lands
        private static final float[] ZONE_Y = {1.66f,1.30f,0.98f,0.52f};   // head, chest, belly, legs
        private static final float[] ZONE_R = {0.20f,0.34f,0.30f,0.26f};
        private static final float[] ZONE_MULT = {HEADSHOT_MULT,1.0f,0.9f,0.7f};
        // =================================================================

        // ================= WEAPON TABLE (SWAP cycles through the three imported weapons) =================
        private static final int W_COUNT = 3;
        static final String[] W_NAME = {"AK-47","M4A1","COLT 1911"};
        static final String[] W_TYPE = {"AUTO","AUTO","SEMI"};
        private static final String[] W_FILE = {"ak","m4","colt"};          // assets: fps_<x>.bsm / e_<x>.bsm
        private static final boolean[] W_AUTO = {true,true,false};
        private static final boolean[] W_SCOPED = {false,true,false};
        static final int[] W_MAG = {30,30,8};
        private static final int[] W_RESERVE = {90,120,40};
        private static final int[] W_DMG = {32,22,34};                        // body damage (head x2, legs x0.7)
        private static final long[] W_INTERVAL = {125000000L,98000000L,210000000L};
        private static final float[] W_SPREAD_HIP = {0.018f,0.014f,0.012f};
        private static final float[] W_SPREAD_ADS = {0.0035f,0.0025f,0.0030f};
        private static final float[] W_KICK = {0.0062f,0.0040f,0.0085f};     // camera kick per shot (rad)
        private static final float[] W_VISKICK = {0.16f,0.12f,0.22f};        // weapon model kick
        private static final float[] W_BLOOM = {0.16f,0.11f,0.30f};
        private static final float[] W_FOV = {48f,26f,56f};                  // ADS field of view
        private static final float[] W_RELOAD_SPEED = {2.4f,2.4f,1.0f};   // plays the reload clip faster/slower
        private static final int[] W_BUZZ = {10,8,14};
        // hip pose in view space {x,y,z,yawDeg} (metres) and eye-to-rear-sight distance for ADS
        private static final float[][] W_HIP = {{0.13f,-0.085f,-0.34f,0f},{0.13f,-0.14f,-0.34f,0f},{0.10f,-0.003f,-0.47f,0f}};
        private static final float[] W_ADS_DIST = {0.22f,0.20f,0.28f};
        // enemy weapon behaviour: firing range (m) and damage multiplier
        private static final float[] EW_RANGE = {30f,30f,20f};
        private static final float[] EW_DMG = {1.15f,0.95f,0.75f};
        private final int[] enemyWeapon = new int[16];
        { for(int ei=0;ei<enemyWeapon.length;ei++) enemyWeapon[ei]=(int)(Math.random()*W_COUNT); }
        // imported models
        private BSkin soldierModel, soldierLod;
        private final BSkin[] fpsModel = new BSkin[W_COUNT], eWeaponModel = new BSkin[W_COUNT];
        private final BSkin.Clip[] fpsIdle = new BSkin.Clip[W_COUNT], fpsFire = new BSkin.Clip[W_COUNT], fpsReload = new BSkin.Clip[W_COUNT];
        private final float[] reloadDur = {1.5f,1.5f,1.5f};
        private final float[][] eWeaponPose = new float[W_COUNT][];
        private final BSkin.Clip[][] soldierClip = new BSkin.Clip[W_COUNT][7];   // idle,walk,crouch,shoot,crouchShoot,deathA,deathB
        private final float[] enemyPose = new float[23*12];
        private final float[] fpsPose = new float[64*12];
        private final float[] wproj = new float[16], wmodel = new float[16], wmvp = new float[16];
        volatile float cpuMs=0f, updMs=0f; volatile int gcCount=0; private float winCpu=0f, winUpd=0f; private int gcLast=-1;
        volatile float worstMs=0f; volatile int slowFrames=0; private long lastTn=0; private float winWorst=0f; private int winSlow=0;
        volatile int stRoad, stProps, stBld, stBack, stEnemy; volatile float fpsShown=0f; volatile int trisShown=0; private long fpsT0=0; private int fpsN=0, statTris=0, lastTris=0;
        private final float[] tmpV4 = new float[4], dropR = new float[9], dropCol = new float[9];
        private final float[] sockM = new float[16], emodel = new float[16], wtmp = new float[16];
        private final float[] enemyMuzzleX = new float[16], enemyMuzzleY = new float[16], enemyMuzzleZ = new float[16];
        private int modelHandle, useModelNormalHandle, eyeHandle, specHandle;
        private float eyeWX, eyeWY, eyeWZ;
        private final int[] enemyHitFlash = new int[16];
        private final int[] enemyAssigned = new int[16];
        // ======================================================================================
        private final int[] wAmmo = new int[W_COUNT], wReserve = new int[W_COUNT];
        { for(int wi=0;wi<W_COUNT;wi++) { wAmmo[wi]=W_MAG[wi]; wReserve[wi]=W_RESERVE[wi]; } }
        private int sndShotSniper, sndShotPistol;
        // =================================================================================
        // Shooting state
        private volatile long fireEdgeNanos = 0L;
        private long autoReloadAt = 0L, lastDamageNanos = 0L;
        private boolean dryClicked = false;
        private float flashRoll = 0f;
        private final float[] flashTmp = new float[16];
        private float bloom = 0f, recoilPitchAccum = 0f, regenAcc = 0f;
        private final long[] enemyStaggerUntil = new long[16];
        private final long[] enemyStaggerStart = new long[16], enemyStrafeUntil = new long[16], enemyClearAt = new long[16];
        private final boolean[] enemyClear = new boolean[16];
        private final float[] enemyStrafeDir = new float[16], enemyPref = new float[16];
        private final int[] enemyBurst = new int[16], enemyDeathVar = new int[16];
        { for(int ei=0;ei<16;ei++) { enemyPref[ei]=0.45f+0.35f*(float)Math.random(); enemyStrafeDir[ei]=Math.random()<0.5?-1f:1f; } }
        private long fireAnimNanos = 0L;
        private int texFlash;
        private final float[] flashCol = {0.60f,0.60f,0.60f,1f};
        private final float[] identPose = {1,0,0,0, 0,1,0,0, 0,0,1,0};
        private BSkin propAsia, propTower, propOld, propLamp, propPower;
        private final long[] enemyFireAt = new long[16];
        // Feedback read by the HUD
        volatile long hitMarkerUntil = 0L;
        volatile int hitMarkerKind = 0;          // 0 hit, 1 headshot, 2 kill
        volatile long hurtUntil = 0L;
        volatile float hurtSrcX = 0f, hurtSrcZ = 0f;
        volatile long killTextUntil = 0L;
        volatile String killText = "";
        // Audio / haptics
        private SoundPool soundPool;
        private Vibrator vibrator;
        private int sndShot, sndDry, sndReload, sndHit, sndHead, sndKill, sndHurt, sndEnemyShot, sndSwap;

        // Small fixed particle pool: avoids per-frame allocations and keeps ES 2.0 performance predictable.
        private static final int PARTICLE_COUNT = 64;
        private final float[] particleX = new float[PARTICLE_COUNT];
        private final float[] particleY = new float[PARTICLE_COUNT];
        private final float[] particleZ = new float[PARTICLE_COUNT];
        private final float[] particleVX = new float[PARTICLE_COUNT];
        private final float[] particleVY = new float[PARTICLE_COUNT];
        private final float[] particleVZ = new float[PARTICLE_COUNT];
        private final float[] particleLife = new float[PARTICLE_COUNT];
        private final float[] particleMaxLife = new float[PARTICLE_COUNT];
        private final float[] particleSize = new float[PARTICLE_COUNT];
        private final int[] particleType = new int[PARTICLE_COUNT]; // 0=dust, 1=spark, 2=smoke, 3=glass shard
        private float ambientDustTimer = 0f;
        private final float[] dustColor = {0.58f,0.55f,0.48f,0.34f};
        private final float[] sparkColor = {1.0f,0.48f,0.10f,0.96f};
        private final float[] glassShardColor = {0.46f,0.72f,0.78f,0.88f};
        private final float[] smokeColor = {0.24f,0.26f,0.27f,0.30f};
        private final float[] bloodColor = {0.55f,0.04f,0.03f,0.95f};
        private final float[] contactShadowColor = {0.015f,0.018f,0.020f,0.30f};
        private final float[] particleDrawColor = new float[4];

        private volatile float moveX, moveY, lookDX, lookDY;
        private volatile boolean firing;
        volatile boolean aiming = false;
        private float aimBlend = 0f;
        private float playerX = 0f, playerY = 1.68f, playerZ = 7.5f;
        private float yaw = 0f, pitch = 0f;
        // Subtle first-person locomotion: eased head-bob, not a constant camera shake.
        private float bobPhase = 0f, bobAmount = 0f;
        private float cameraBobX = 0f, cameraBobY = 0f;
        private long lastFrameNanos, lastShotNanos;
        private int screenWidth = 1, screenHeight = 1;
        volatile int ammo = 30, reserve = 90;
        private float recoil = 0f, muzzle = 0f;
        private long reloadStartedNanos = 0L;
        private int reloadPendingAmmo = 0;
        private float weaponReloadDip = 0f, weaponReloadTilt = 0f, magazineTravel = 0f;
        private int weaponIndex = 0;
        private long weaponSwapStartedNanos = 0L;
        private boolean weaponSwapChanged = false;
        private float weaponSwapDip = 0f;
        volatile int playerHealth = 100;
        private final float[] parkedVehicleX = {-5.0f,5.2f,-4.8f,-5.0f,5.0f,-5.0f,5.0f,-5.0f,5.0f,-5.0f,5.0f,-5.0f};
        private final float[] parkedVehicleZ = {-20f,-45f,-62f,-145f,-287f,-429f,-571f,-713f,-855f,-997f,-1139f,-1281f};
        private final float[] enemyX = {-2.8f, 3.2f, 5.6f, -4.2f, 4.6f, -1.5f, 5.2f, -5.0f, 2.4f, -3.8f, 4.1f, -1.8f, 5.0f, -4.7f, 2.8f, -3.5f};
        private final float[] enemyZ = {-34f, -58f, -82f, -178f, -258f, -348f, -438f, -528f, -618f, -708f, -798f, -888f, -978f, -1118f, -1288f, -1370f};
        private final int[] enemyHealth = {100,100,100,100,100,100,100,100,100,100,100,100,100,100,100,100};
        // Timestamp of each enemy death; corpses remain in the scene after the fall.
        private final long[] enemyDyingAt = new long[16];
        private float enemyFallAngleRender = 0f;
        private final long[] enemyNextShot = new long[16];
        private final long[] enemyCoverUntil = new long[16];
        private final long[] enemyNextCover = new long[16];
        private final long[] enemyFlashUntil = new long[16];
        private final long[] enemyTracerUntil = new long[16];
        private final boolean[] enemyCrouched = new boolean[16];
        private final float[] enemyYaw = new float[16];
        private final float[] enemyWalkPhase = {0f,1.7f,3.1f,0.8f,2.2f,4.1f,1.1f,3.4f,5.2f,2.7f,0.4f,4.7f,1.9f,3.8f,5.5f,2.3f};
        private final float[] enemyMoveBlend = new float[16];
        private final float[] enemyCrouchBlend = new float[16];
        private final float[] enemyRecoil = new float[16];
        private final float[] enemyCoverX = {-5.8f,5.8f,-5.8f,5.8f,-5.8f,5.8f,-5.8f,5.8f,-5.8f,5.8f,-5.8f,5.8f,-5.8f,5.8f,-5.8f,5.8f};
        volatile boolean gameOver = false;
        volatile boolean missionWon = false;
        volatile float damageFlash = 0f;

        private final float[] road = {0.105f,0.105f,0.10f,1};
        private final float[] asphalt = {0.16f,0.17f,0.18f,1};
        private final float[] sidewalk = {0.42f,0.40f,0.36f,1};
        private final float[] groundCol = {0.19f,0.18f,0.16f,1};
        private final float[] concrete = {0.43f,0.40f,0.35f,1};
        private final float[] darkConcrete = {0.19f,0.21f,0.22f,1};
        private final float[] brick = {0.42f,0.25f,0.18f,1};
        private final float[] glass = {0.055f,0.19f,0.27f,1};
        private final float[] windowLit = {0.52f,0.43f,0.25f,1};
        private final float[] metal = {0.22f,0.25f,0.27f,1};
        private final float[] yellow = {0.85f,0.62f,0.12f,1};
        private final float[] white = {0.78f,0.79f,0.75f,1};
        private final float[] red = {0.62f,0.10f,0.07f,1};
        private final float[] blue = {0.12f,0.22f,0.30f,1};
        private final float[] green = {0.13f,0.22f,0.13f,1};
        private final float[] black = {0.055f,0.06f,0.065f,1};
        private final float[] weapon = {0.095f,0.105f,0.11f,1};
        private final float[] tacticalGlove = {0.045f,0.052f,0.050f,1};
        private final float[] sleeve = {0.075f,0.085f,0.078f,1};
        private final float[] gloveDetail = {0.105f,0.115f,0.105f,1};
        private final float[] sight = {0.9f,0.92f,0.82f,1};

        private static final float[] CUBE = {
            -0.5f,-0.5f,0.5f, 0.5f,-0.5f,0.5f, 0.5f,0.5f,0.5f,
            -0.5f,-0.5f,0.5f, 0.5f,0.5f,0.5f, -0.5f,0.5f,0.5f,
            -0.5f,-0.5f,-0.5f, -0.5f,0.5f,-0.5f, 0.5f,0.5f,-0.5f,
            -0.5f,-0.5f,-0.5f, 0.5f,0.5f,-0.5f, 0.5f,-0.5f,-0.5f,
            -0.5f,0.5f,-0.5f, -0.5f,0.5f,0.5f, 0.5f,0.5f,0.5f,
            -0.5f,0.5f,-0.5f, 0.5f,0.5f,0.5f, 0.5f,0.5f,-0.5f,
            -0.5f,-0.5f,-0.5f, 0.5f,-0.5f,-0.5f, 0.5f,-0.5f,0.5f,
            -0.5f,-0.5f,-0.5f, 0.5f,-0.5f,0.5f, -0.5f,-0.5f,0.5f,
            0.5f,-0.5f,-0.5f, 0.5f,0.5f,-0.5f, 0.5f,0.5f,0.5f,
            0.5f,-0.5f,-0.5f, 0.5f,0.5f,0.5f, 0.5f,-0.5f,0.5f,
            -0.5f,-0.5f,-0.5f, -0.5f,-0.5f,0.5f, -0.5f,0.5f,0.5f,
            -0.5f,-0.5f,-0.5f, -0.5f,0.5f,0.5f, -0.5f,0.5f,-0.5f
        };

        GameRenderer(Context context) { this.context = context.getApplicationContext(); }

        void setMove(float x,float y) { moveX=x; moveY=y; }
        private final Object lookLock=new Object();
        void addLook(float x,float y) { synchronized(lookLock) { lookDX+=x; lookDY+=y; } }
        void setFire(boolean value) { firing=value; if(value) fireEdgeNanos=System.nanoTime(); }
        void setAim(boolean value) { aiming=value; }
        void reload() {
            if (reloadStartedNanos != 0L || weaponSwapStartedNanos != 0L || ammo >= W_MAG[weaponIndex] || reserve <= 0 || gameOver) return;
            int need = W_MAG[weaponIndex]-ammo;
            reloadPendingAmmo = Math.min(need,reserve);
            reloadStartedNanos = System.nanoTime();
            autoReloadAt = 0L;
            play(sndReload,0.9f,1f);
        }

        void swapWeapon() {
            if(weaponSwapStartedNanos!=0L || reloadStartedNanos!=0L || gameOver) return;
            weaponSwapStartedNanos=System.nanoTime();
            weaponSwapChanged=false;
            play(sndSwap,0.8f,1f);
        }

        private void updateWeaponHandling(float dt,long now) {
            if(weaponSwapStartedNanos!=0L) {
                float st=(now-weaponSwapStartedNanos)/1000000000f;
                if(st<0.30f) weaponSwapDip=st/0.30f*0.62f;
                else {
                    if(!weaponSwapChanged) { switchWeapon((weaponIndex+1)%W_COUNT); weaponSwapChanged=true; }
                    weaponSwapDip=Math.max(0.0f,0.62f*(1.0f-(st-0.30f)/0.34f));
                }
                if(st>=0.64f) { weaponSwapDip=0f; weaponSwapStartedNanos=0L; weaponSwapChanged=false; }
            } else weaponSwapDip+=(0f-weaponSwapDip)*Math.min(1f,dt*10f);
            if(reloadStartedNanos==0L) {
                weaponReloadDip += (0f-weaponReloadDip)*Math.min(1f,dt*10f);
                weaponReloadTilt += (0f-weaponReloadTilt)*Math.min(1f,dt*10f);
                magazineTravel += (0f-magazineTravel)*Math.min(1f,dt*10f);
                return;
            }
            float t=(now-reloadStartedNanos)/1000000000f*W_RELOAD_SPEED[weaponIndex];
            if(t<0f)t=0f;
            // The reload animation clip (magazine out/in, left hand) drives the whole motion.
            weaponReloadDip=0f; weaponReloadTilt=0f; magazineTravel=0f;
            if(t>=reloadDur[weaponIndex]) {
                ammo=Math.min(W_MAG[weaponIndex],ammo+reloadPendingAmmo);
                reserve=Math.max(0,reserve-reloadPendingAmmo);
                reloadPendingAmmo=0;
                reloadStartedNanos=0L;
            }
        }

        @Override
        public void onSurfaceCreated(javax.microedition.khronos.opengles.GL10 gl,
                                      javax.microedition.khronos.egl.EGLConfig config) {
            GLES20.glClearColor(0.22f,0.48f,0.68f,1f);
            initAudio();
            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glDepthFunc(GLES20.GL_LEQUAL);
            GLES20.glEnable(GLES20.GL_CULL_FACE);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
                        String vs = "uniform mat4 uMVPMatrix; uniform mat4 uModel; uniform float uUseModelNormal; uniform vec2 uUvScale; uniform mat4 uBones[23]; uniform float uSkinning; attribute vec4 aPosition; attribute vec2 aTexCoord; attribute vec4 aJoints; attribute vec4 aWeights; attribute vec3 aNormal; attribute vec3 aColor; varying vec3 vColor; varying vec3 vNormal; varying vec2 vUV; varying vec3 vLocal; varying float vFogDepth; varying vec3 vWorldPos; mat4 boneAt(float i){if(i<0.5) return uBones[0];if(i<1.5) return uBones[1];if(i<2.5) return uBones[2];if(i<3.5) return uBones[3];if(i<4.5) return uBones[4];if(i<5.5) return uBones[5];if(i<6.5) return uBones[6];if(i<7.5) return uBones[7];if(i<8.5) return uBones[8];if(i<9.5) return uBones[9];if(i<10.5) return uBones[10];if(i<11.5) return uBones[11];if(i<12.5) return uBones[12];if(i<13.5) return uBones[13];if(i<14.5) return uBones[14];if(i<15.5) return uBones[15];if(i<16.5) return uBones[16];if(i<17.5) return uBones[17];if(i<18.5) return uBones[18];if(i<19.5) return uBones[19];if(i<20.5) return uBones[20];if(i<21.5) return uBones[21];return uBones[22];} void main(){vec4 skinned=aPosition; vec3 nrm=aNormal; if(uSkinning>0.5){mat4 skin=boneAt(aJoints.x)*aWeights.x+boneAt(aJoints.y)*aWeights.y+boneAt(aJoints.z)*aWeights.z+boneAt(aJoints.w)*aWeights.w; skinned=skin*aPosition; nrm=mat3(skin[0].xyz,skin[1].xyz,skin[2].xyz)*aNormal;} vec4 clip=uMVPMatrix*skinned; gl_Position=clip; vFogDepth=clip.w; vUV=aTexCoord*uUvScale; vLocal=skinned.xyz; if(uUseModelNormal>0.5){vNormal=mat3(uModel[0].xyz,uModel[1].xyz,uModel[2].xyz)*nrm; vWorldPos=(uModel*skinned).xyz;} else {vNormal=nrm; vWorldPos=skinned.xyz;} vColor=aColor;}";
            String fs = "precision mediump float; uniform vec4 uColor; uniform sampler2D uTexture; uniform float uUseTexture; uniform float uFogStart; uniform float uFogEnd; uniform vec3 uFogColor; uniform float uUseNormal; uniform float uUseVColor; uniform vec3 uLightDir; uniform vec3 uEye; uniform vec2 uSpec; varying vec3 vColor; varying vec3 vNormal; varying vec2 vUV; varying vec3 vLocal; varying float vFogDepth; varying vec3 vWorldPos; void main(){vec4 tex=texture2D(uTexture,vUV); vec3 base=mix(uColor.rgb,tex.rgb*uColor.rgb*1.75,uUseTexture); base=mix(base,vColor,uUseVColor); vec3 a=abs(vLocal); vec3 n; if(a.x>=a.y && a.x>=a.z)n=vec3(sign(vLocal.x),0.0,0.0); else if(a.y>=a.x && a.y>=a.z)n=vec3(0.0,sign(vLocal.y),0.0); else n=vec3(0.0,0.0,sign(vLocal.z)); vec3 lightDir=normalize(vec3(-0.38,0.82,0.42)); if(uUseNormal>0.5){n=normalize(vNormal); lightDir=normalize(uLightDir);} float diffuse=max(dot(n,lightDir),0.0); float lighting=(0.78+0.48*diffuse)*(0.96+0.12*max(n.y,0.0)); float grain=fract(sin(dot(floor(vLocal.xy*73.0+vLocal.z*31.0),vec2(12.9898,78.233)))*43758.5453); float detail=mix(0.965+0.035*grain,1.0,step(0.5,uUseNormal)); vec3 lit=base*lighting*detail; if(uSpec.x>0.0 && uUseNormal>0.5){vec3 V=normalize(uEye-vWorldPos); vec3 H=normalize(lightDir+V); float sp=pow(max(dot(n,H),0.0),uSpec.y)*uSpec.x; lit+=vec3(sp)*vec3(1.0,0.96,0.88);} float fog=smoothstep(uFogStart,uFogEnd,vFogDepth); gl_FragColor=vec4(mix(lit,uFogColor,fog),uColor.a);}";

int v=compile(GLES20.GL_VERTEX_SHADER,vs), f=compile(GLES20.GL_FRAGMENT_SHADER,fs);
            program=GLES20.glCreateProgram();
            GLES20.glAttachShader(program,v); GLES20.glAttachShader(program,f);
            GLES20.glLinkProgram(program);
            int[] status=new int[1];
            GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,status,0);
            if(status[0]==0) throw new RuntimeException("OpenGL link: "+GLES20.glGetProgramInfoLog(program));
            positionHandle=GLES20.glGetAttribLocation(program,"aPosition");
            jointsHandle=GLES20.glGetAttribLocation(program,"aJoints");
            weightsHandle=GLES20.glGetAttribLocation(program,"aWeights");
            bonesHandle=GLES20.glGetUniformLocation(program,"uBones[0]");
            skinningHandle=GLES20.glGetUniformLocation(program,"uSkinning");
            mvpHandle=GLES20.glGetUniformLocation(program,"uMVPMatrix");
            colorHandle=GLES20.glGetUniformLocation(program,"uColor");
            uvHandle=GLES20.glGetAttribLocation(program,"aTexCoord");
            textureHandle=GLES20.glGetUniformLocation(program,"uTexture");
            useTextureHandle=GLES20.glGetUniformLocation(program,"uUseTexture");
            uvScaleHandle=GLES20.glGetUniformLocation(program,"uUvScale");
            fogStartHandle=GLES20.glGetUniformLocation(program,"uFogStart");
            fogEndHandle=GLES20.glGetUniformLocation(program,"uFogEnd");
            fogColorHandle=GLES20.glGetUniformLocation(program,"uFogColor");
            normalHandle=GLES20.glGetAttribLocation(program,"aNormal");
            useNormalHandle=GLES20.glGetUniformLocation(program,"uUseNormal");
            colorAttrHandle=GLES20.glGetAttribLocation(program,"aColor");
            useVColorHandle=GLES20.glGetUniformLocation(program,"uUseVColor");
            lightDirHandle=GLES20.glGetUniformLocation(program,"uLightDir");
            modelHandle=GLES20.glGetUniformLocation(program,"uModel");
            useModelNormalHandle=GLES20.glGetUniformLocation(program,"uUseModelNormal");
            eyeHandle=GLES20.glGetUniformLocation(program,"uEye");
            specHandle=GLES20.glGetUniformLocation(program,"uSpec");
            cubeBuffer=createTexturedCubeBuffer();
            // External square PNG textures loaded from the Sketchware Assets folder.
            texAsphalt=loadAssetTexture("road_asphalt.png");
            texSidewalk=loadAssetTexture("sidewalk_concrete.png");
            texWallConcrete=loadAssetTexture("wall_concrete.png");
            texBrick=loadAssetTexture("wall_brick.png");
            texDirt=loadAssetTexture("ground_dirt.png");
            texMetal=loadAssetTexture("metal_surface.png");
            texVehicle=loadAssetTexture("vehicle_paint.png");
            texCache.clear();
            roadModel=loadStaticModel("road_tile.bfm");
            aptPsx=loadStaticModel("apt_psx.bfm");
            aptTower=loadStaticModel("apt_tower.bfm");
            carRusty=loadStaticModel("car_rusty.bfm");
            carWreck=loadStaticModel("car_wreck.bfm");
            texGlass=loadAssetTexture("glass_window.png");
            sphereBuffer = createSphereBuffer(16, 24);
            // Imported skeletal models (converted offline to .bsm: bones, JPEG textures, baked clips).
            try {
                soldierModel=BSkin.load(this,context,"soldier.bsm");
                try { soldierLod=BSkin.load(this,context,"soldier_lod.bsm"); } catch(Exception e) { soldierLod=null; }
                String[] kinds={"idle","walk","shoot","hit","death_a","death_b","death_c"};
                for(int wi=0;wi<W_COUNT;wi++) {
                    fpsModel[wi]=BSkin.load(this,context,"fps_"+W_FILE[wi]+".bsm");
                    eWeaponModel[wi]=BSkin.load(this,context,"e_"+W_FILE[wi]+".bsm");
                    fpsIdle[wi]=fpsModel[wi].clip("idle"); fpsFire[wi]=fpsModel[wi].clip("fire"); fpsReload[wi]=fpsModel[wi].clip("reload");
                    if(fpsReload[wi]!=null) reloadDur[wi]=fpsReload[wi].frames/fpsReload[wi].fps;
                    eWeaponPose[wi]=new float[eWeaponModel[wi].nBones*12];
                    eWeaponModel[wi].pose(eWeaponModel[wi].clip("idle"),0f,eWeaponPose[wi]);
                    for(int k=0;k<kinds.length;k++) soldierClip[wi][k]=soldierModel.clip(kinds[k]+"_"+W_FILE[wi]);
                }
                texFlash=cachedTexture("muzzle_flash.png");
                propAsia=BSkin.load(this,context,"b_asia.bsm"); propTower=BSkin.load(this,context,"b_tower.bsm");
                propOld=BSkin.load(this,context,"b_old.bsm"); propLamp=BSkin.load(this,context,"p_lamp.bsm");
            } catch (Exception e) {
                soldierModel=null;
                android.util.Log.e("BFTC_MODEL","Failed to load .bsm models (check the Assets folder)",e);
            }
        }

        @Override
        public void onSurfaceChanged(javax.microedition.khronos.opengles.GL10 gl,int width,int height) {
            screenWidth=Math.max(1,width); screenHeight=Math.max(1,height);
            GLES20.glViewport(0,0,width,height);
            Matrix.perspectiveM(projection,0,72f,(float)width/(float)Math.max(1,height),0.1f,180f);
        }

        @Override
        public void onDrawFrame(javax.microedition.khronos.opengles.GL10 gl) {
            long cpuA=System.nanoTime();
            drawFrameBody(gl);
            float cms=(System.nanoTime()-cpuA)/1000000f; if(cms>winCpu) winCpu=cms;
        }

        private void drawFrameBody(javax.microedition.khronos.opengles.GL10 gl) {
            { long tn=System.nanoTime(); fpsN++; lastTris=statTris; statTris=0;
              if(lastTn!=0) { float ms=(tn-lastTn)/1000000f; if(ms>winWorst) winWorst=ms; if(ms>25f) winSlow++; }
              lastTn=tn;
              if(fpsT0==0) fpsT0=tn;
              if(tn-fpsT0>=1000000000L) { fpsShown=fpsN*1e9f/(tn-fpsT0); trisShown=lastTris; worstMs=winWorst; slowFrames=winSlow; cpuMs=winCpu; updMs=winUpd; winCpu=0f; winUpd=0f;
                try { int g=Integer.parseInt(android.os.Debug.getRuntimeStat("art.gc.gc-count")); if(gcLast>=0) gcCount=g-gcLast; gcLast=g; } catch(Throwable t) { gcCount=-1; } winWorst=0f; winSlow=0; fpsN=0; fpsT0=tn; } }
            long now=System.nanoTime();
            float dt=lastFrameNanos==0?0.016f:(now-lastFrameNanos)/1000000000f;
            lastFrameNanos=now; if(dt>0.05f)dt=0.05f;
            long updA=System.nanoTime();
            update(dt,now);
            { float ums=(System.nanoTime()-updA)/1000000f; if(ums>winUpd) winUpd=ums; }
            float currentFov = 72.0f - (72.0f-W_FOV[weaponIndex])*aimBlend;
            Matrix.perspectiveM(projection,0,currentFov,(float)screenWidth/(float)Math.max(1,screenHeight),0.1f,180f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT|GLES20.GL_DEPTH_BUFFER_BIT);
            if(program==0||cubeBuffer==null)return;
            GLES20.glUseProgram(program);
            GLES20.glUniform1f(useNormalHandle,0f);
            GLES20.glUniform1f(useVColorHandle,0f);
            // Atmospheric depth: distant geometry gradually blends into the existing clear-sky color.
            GLES20.glUniform1f(fogStartHandle, 34.0f);
            GLES20.glUniform1f(fogEndHandle, 112.0f);
            GLES20.glUniform3f(fogColorHandle, 0.22f, 0.48f, 0.68f);

            float dx=(float)Math.sin(yaw), dz=(float)-Math.cos(yaw);
            // Apply the same small offset to eye and target so the view direction stays stable.
            float eyeX = playerX + cameraBobX;
            float eyeY = playerY + cameraBobY;
            Matrix.setLookAtM(view,0,eyeX,eyeY,playerZ,
                    eyeX+dx*(float)Math.cos(pitch),eyeY+(float)Math.sin(pitch),
                    playerZ+dz*(float)Math.cos(pitch),0,1,0);
            Matrix.multiplyMM(vp,0,projection,0,view,0);
            eyeWX=eyeX; eyeWY=eyeY; eyeWZ=playerZ;

            int t0=statTris;
            drawStreet(); int t1=statTris;
            drawRoadsideDamage();
            drawStreetFurniture();
            drawVehicles(); int t2=statTris;
            drawBuildings(); int t3=statTris;
            drawBackdrop(); int t4=statTris;
            drawTargets(); int t5=statTris;
            drawParticles();
            drawWeapon();
            stRoad=t1-t0; stProps=t2-t1; stBld=t3-t2; stBack=t4-t3; stEnemy=t5-t4;
        }

        private void update(float dt,long now) {
            float lookSensitivity = 0.0030f*(1.0f-(1.0f-W_FOV[weaponIndex]/72.0f)*aimBlend);
            float ldx,ldy;
            synchronized(lookLock) { ldx=lookDX; ldy=lookDY; lookDX=0f; lookDY=0f; }   // UI thread adds, GL thread takes: no lost touch movement
            yaw+=ldx*lookSensitivity; pitch-=ldy*lookSensitivity;
            if(pitch>1.2f)pitch=1.2f; if(pitch< -1.2f)pitch=-1.2f;
            float forward=-moveY, strafe=moveX, speed=4.4f;
            float s=(float)Math.sin(yaw), c=(float)Math.cos(yaw);
            float oldX = playerX, oldZ = playerZ;
            if (!gameOver) {
                float nextX = playerX + (s*forward+c*strafe)*speed*dt;
                float nextZ = playerZ + (-c*forward+s*strafe)*speed*dt;
                // Resolve axes separately so the player slides along obstacles.
                if (!blocked(nextX, playerZ)) playerX = nextX;
                if (!blocked(playerX, nextZ)) playerZ = nextZ;
            }
            // Bob only while actually translating; ease in/out to avoid abrupt camera motion.
            float movedX = playerX-oldX, movedZ = playerZ-oldZ;
            float actualSpeed = (float)Math.sqrt(movedX*movedX + movedZ*movedZ) / Math.max(dt,0.001f);
            float wantedBob = Math.min(1f, actualSpeed / speed);
            bobAmount += (wantedBob-bobAmount) * Math.min(1f, dt*9.0f);
            if (bobAmount < 0.001f) bobAmount = 0f;
            aimBlend += ((aiming ? 1.0f : 0.0f)-aimBlend)*Math.min(1.0f,dt*9.0f);
            if (bobAmount > 0f) bobPhase += dt * (wantedBob > 0.05f ? 7.2f : 4.0f);
            // Gentle head movement only; the first-person weapon is deliberately screen-stabilized.
            cameraBobY = (float)Math.sin(bobPhase*2.0f) * 0.014f * bobAmount;
            cameraBobX = (float)Math.sin(bobPhase) * 0.005f * bobAmount;
            if(playerX< -40.0f)playerX=-40.0f;
            if(playerX>40.0f)playerX=40.0f;
            if(playerZ< -1402f)playerZ=-1402f;
            if(playerZ>18f)playerZ=18f;
            if(recoil>0)recoil=Math.max(0,recoil-dt*2.4f);
            if(bloom>0f) bloom=Math.max(0f,bloom-dt*2.4f);
            // After the trigger is released the muzzle climb settles back down (about half of it).
            if(recoilPitchAccum>0f && now-lastShotNanos>110000000L) {
                float back=Math.min(recoilPitchAccum*0.5f,dt*0.20f);
                pitch-=back; recoilPitchAccum-=back*2f;
            }
            if(autoReloadAt!=0L && now>=autoReloadAt) { autoReloadAt=0L; reload(); }
            if(!gameOver && lastDamageNanos!=0L && playerHealth<REGEN_CAP && now-lastDamageNanos>REGEN_DELAY) {
                regenAcc+=REGEN_PER_SEC*dt;
                int add=(int)regenAcc;
                if(add>0) { playerHealth=Math.min(REGEN_CAP,playerHealth+add); regenAcc-=add; }
            }
            if(muzzle>0)muzzle=Math.max(0,muzzle-dt*7f);
            if(damageFlash>0) damageFlash=Math.max(0, damageFlash-dt*1.8f);
            updateEnemies(dt, now);
            updateWeaponHandling(dt, now);
            updateParticles(dt);
            ambientDustTimer += dt;
            if (ambientDustTimer >= 0.22f) {
                ambientDustTimer = 0f;
                spawnParticles(playerX + (float)(Math.random()*8.0-4.0),
                        0.35f + (float)Math.random()*1.8f,
                        playerZ - 3.0f - (float)Math.random()*13.0f, 1, 0);
            }
            boolean edge=fireEdgeNanos!=0L && now-fireEdgeNanos<170000000L;
            if(!edge) fireEdgeNanos=0L;
            boolean wantShot=W_AUTO[weaponIndex]?(firing||edge):edge;      // semi / bolt = one shot per tap
            long cooldown=W_INTERVAL[weaponIndex];
            if(wantShot && !gameOver && reloadStartedNanos==0L && weaponSwapStartedNanos==0L && now-lastShotNanos>cooldown) {
                fireEdgeNanos=0L;
                lastShotNanos=now;
                if(ammo>0) {
                    ammo--; recoil=W_VISKICK[weaponIndex]; muzzle=1f; lastShotNanos=now; fireAnimNanos=now;
                    firePlayerShot();
                    checkTargetHit(now);
                    if(ammo==0 && reserve>0) autoReloadAt=now+320000000L;
                } else {
                    if(!dryClicked) { dryClicked=true; play(sndDry,0.8f,1f); }
                    if(reserve>0) reload();
                }
            }
            if(!firing) dryClicked=false;
        }

        private boolean hitVehicle(float x,float z) {
            for(int i=0;i<parkedVehicleZ.length;i++) {
                float vx=parkedVehicleX[i], vz=parkedVehicleZ[i];
                if(Math.abs(z-vz)>7.0f || Math.abs(x-vx)>7.0f) continue;
                int h=(int)Math.abs(Math.round(vz)/7)+(vx>0f?1:0);
                boolean wreck=(h%2==0);
                float yawDeg=((h*37)%5-2)*6f+((h%3==0)?180f:0f);
                SModel cm=wreck?carWreck:carRusty;
                float ccx=0f, ccz=0f, hx=1.25f, hz=2.45f;
                if(cm!=null && cm.maxX>cm.minX) {
                    ccx=(cm.minX+cm.maxX)*0.5f; ccz=(cm.minZ+cm.maxZ)*0.5f;
                    hx=(cm.maxX-cm.minX)*0.5f+0.05f; hz=(cm.maxZ-cm.minZ)*0.5f+0.05f;
                }
                double rad=Math.toRadians(yawDeg);
                float cr=(float)Math.cos(rad), sr=(float)Math.sin(rad);
                float dx=x-vx, dz=z-vz;
                float lx=dx*cr-dz*sr-ccx, lz=dx*sr+dz*cr-ccz;
                float qx=Math.max(Math.abs(lx)-hx,0f), qz=Math.max(Math.abs(lz)-hz,0f);
                if(qx*qx+qz*qz<0.16f) return true;
            }
            return false;
        }

        private boolean blocked(float x, float z) {
            if (x < -8.35f || x > 8.35f) return true;          // street corridor: buildings / void are out of bounds
            if (z > 17.6f || z < -1401.5f) return true;
            // Building footprints: gaps at every tenth block form actual passable cross streets.
            int bi=(int)Math.floor((8.0f-z)/28.5f);                       // only the neighbouring blocks can matter
            for(int i=Math.max(0,bi-1);i<=Math.min(49,bi+2);i++) {
                if(i%10==5) continue;
                float bz=8.0f-i*28.5f;
                if(Math.abs(bz-z)>11.0f) continue;
                if(inside(x,z,-13.0f,bz,4.55f,8.9f)) return true;
                if(inside(x,z, 13.0f,bz,4.55f,8.9f)) return true;
            }
            // Every parked vehicle is solid (oriented box that matches how the model is drawn).
            if (hitVehicle(x,z)) return true;
            int pb=(int)Math.floor(-z/14.5f);
            int pLo=Math.max(0,pb-3), pHi=Math.min(95,pb+3);               // props repeat every 14.5 m: test only the ones next to this point
            // Concrete barriers and street cabinets.
            for (int i=pLo;i<=pHi;i++) {
                float zz=10-i*14.5f;
                if (isJunctionZone(zz)) continue;
                if (inside(x,z,-6.9f,zz-10f,1.05f,0.72f)) return true;
                if (inside(x,z, 6.9f,zz-10f,1.05f,0.72f)) return true;
                if (inside(x,z,-7.4f,zz-4f,0.62f,0.62f)) return true;
                if (inside(x,z, 7.4f,zz-4f,0.62f,0.62f)) return true;
            }
            // Bollards and traffic-sign bases along both sidewalks.
            for (int i=pLo;i<=pHi;i++) {
                float zz=10-i*14.5f;
                if (isJunctionZone(zz)) continue;
                if (inside(x,z,-7.75f,zz-2f,0.30f,0.30f)) return true;
                if (inside(x,z, 7.75f,zz-2f,0.30f,0.30f)) return true;
                if (inside(x,z,-7.9f,zz-7f,0.30f,0.30f)) return true;
                if (inside(x,z, 7.9f,zz-7f,0.30f,0.30f)) return true;
            }
            // Small broken-concrete piles generated beside the curb.
            int debrisBase=(int)Math.floor(z/12.0f);
            for(int n=debrisBase-2;n<=debrisBase+2;n++) {
                if(n%2==0) {
                    float debrisZ=n*12.0f-2.1f;
                    if(isJunctionZone(debrisZ)) continue;
                    float side=-1.0f;
                    float rx=side*(6.15f+(Math.abs(n*19)%4)*0.28f);
                    if(inside(x,z,rx,n*12.0f-2.1f,0.48f,0.42f)) return true;
                }
            }
            // Roadside crates / rubble.
            for (int i=pLo;i<=pHi;i++) {
                float zz=4-i*14.5f;
                if (isJunctionZone(zz)) continue;
                float cx=(i%2==0?-6.6f:6.6f);
                if (inside(x,z,cx,zz,0.78f,0.72f)) return true;
            }
            return false;
        }

        private boolean inside(float x,float z,float cx,float cz,float rx,float rz) {
            float dx=x-cx, dz=z-cz;
            // Circular player footprint against expanded rectangular obstacle.
            float qx=Math.max(Math.abs(dx)-rx,0f);
            float qz=Math.max(Math.abs(dz)-rz,0f);
            return qx*qx+qz*qz < 0.20f;
        }

        private void checkTargetHit(long now) {
            float cp=(float)Math.cos(pitch), sp=(float)Math.sin(pitch);
            float sy=(float)Math.sin(yaw), cy=(float)Math.cos(yaw);
            float fx=sy*cp, fy=sp, fz=-cy*cp;                 // camera forward
            float ux=-sy*fy, uy=sy*fx-cy*fz, uz=cy*fy;        // camera up (right x forward), right = (cy,0,sy)
            // Bullet spread: tight when aiming, wider when moving / during sustained fire.
            float moveFactor=Math.min(1f,(float)Math.sqrt(moveX*moveX+moveY*moveY));
            float spread=W_SPREAD_HIP[weaponIndex]*(1f-aimBlend)+W_SPREAD_ADS[weaponIndex]*aimBlend
                    +moveFactor*0.010f*(W_SPREAD_HIP[weaponIndex]/0.016f)*(1f-0.6f*aimBlend)
                    +bloom*0.018f*(1f-0.5f*aimBlend);
            float ang=(float)(Math.random()*Math.PI*2.0);
            float rad=(float)Math.sqrt(Math.random())*spread;
            float ox=(float)Math.cos(ang)*rad, oy=(float)Math.sin(ang)*rad;
            float dirX=fx+cy*ox+ux*oy, dirY=fy+uy*oy, dirZ=fz+sy*ox+uz*oy;
            float inv=1f/(float)Math.sqrt(dirX*dirX+dirY*dirY+dirZ*dirZ);
            dirX*=inv; dirY*=inv; dirZ*=inv;
            float ex=playerX+cameraBobX, ey=playerY+cameraBobY, ez=playerZ;

            // Cars, barriers, crates, walls and the ground stop the bullet before it reaches an enemy behind them.
            float bestT=worldRayDistance(ex,ey,ez,dirX,dirY,dirZ,65f);
            int hitEnemy=-1, hitZone=0;
            for(int i=0;i<enemyHealth.length;i++) {
                if(enemyHealth[i]<=0) continue;
                float tx=enemyX[i]-ex, tz=enemyZ[i]-ez;
                if(tx*tx+tz*tz>70f*70f) continue;
                for(int k=0;k<ZONE_Y.length;k++) {
                    float ty=ZONE_Y[k]-0.42f*enemyCrouchBlend[i]-ey;
                    float along=tx*dirX+ty*dirY+tz*dirZ;
                    if(along<0.3f || along>=bestT) continue;
                    float d2=tx*tx+ty*ty+tz*tz-along*along;
                    if(d2<ZONE_R[k]*ZONE_R[k]) { bestT=along; hitEnemy=i; hitZone=k; }
                }
            }
            if(hitEnemy>=0) {
                int i=hitEnemy;
                float hx=ex+dirX*bestT, hy=ey+dirY*bestT, hz=ez+dirZ*bestT;
                int base=W_DMG[weaponIndex];
                int damage=Math.round(base*ZONE_MULT[hitZone]);
                int previous=enemyHealth[i];
                enemyHealth[i]=Math.max(0,previous-damage);
                boolean head=(hitZone==0);
                boolean killed=(previous>0 && enemyHealth[i]==0);
                spawnParticles(hx,hy,hz,head?7:5,4);
                spawnParticles(hx,hy,hz,2,0);
                hitMarkerKind=killed?2:(head?1:0);
                hitMarkerUntil=now+140000000L;
                if(killed) {
                    enemyDyingAt[i]=now;
                    enemyDeathVar[i]=(int)(Math.random()*3);
                    enemyMoveBlend[i]=0f;
                    enemyCrouched[i]=false;
                    spawnParticles(enemyX[i],0.18f,enemyZ[i],9,2);
                    int reward=Math.max(2,Math.round(AMMO_PER_KILL*W_MAG[weaponIndex]/30f));
                    reserve=Math.min(W_RESERVE[weaponIndex]*2,reserve+reward);
                    playerHealth=Math.min(100,playerHealth+HEAL_PER_KILL);
                    killText=(head?"HEADSHOT":"ENEMY DOWN")+"  +"+reward;
                    killTextUntil=now+1100000000L;
                    play(sndKill,0.9f,1f); buzz(35);
                } else {
                    // A hit makes the enemy flinch and interrupts the shot he was lining up.
                    enemyStaggerStart[i]=now;
                    enemyStaggerUntil[i]=now+(head?680000000L:480000000L);
                    enemyNextShot[i]=Math.max(enemyNextShot[i],now+(head?1100000000L:800000000L));
                    enemyFireAt[i]=0L; enemyBurst[i]=0; enemyShootUntil[i]=0L;
                    play(head?sndHead:sndHit,head?1f:0.8f,1f); buzz(head?22:10);
                }
            } else {
                spawnEnvironmentImpact(dirX,dirY,dirZ);
            }
            boolean allDown = true;
            for (int hp : enemyHealth) if (hp > 0) { allDown = false; break; }
            if (allDown) {
                missionWon = true;
                gameOver = true;
                firing = false;
            }
        }

        /** Distance along the ray to the first solid thing (ground, facade, car, barrier, crate). */
        private float worldRayDistance(float ex,float ey,float ez,float dx,float dy,float dz,float maxT) {
            for(float t=0.6f;t<maxT;t+=0.5f) {
                float py=ey+dy*t;
                if(py<0.02f) return t;
                float px=ex+dx*t, pz=ez+dz*t;
                if(Math.abs(px)>8.3f) { if(py<30f && blocked(px,pz)) return t; }
                else if(py<1.55f && blocked(px,pz)) return t;
            }
            return maxT;
        }

        private void firePlayerShot() {
            int shotSnd=(weaponIndex==2&&sndShotPistol!=0)?sndShotPistol:sndShot;
            play(shotSnd,1f,0.96f+0.08f*(float)Math.random());
            buzz(W_BUZZ[weaponIndex]);
            float base=W_KICK[weaponIndex];
            float k=base*(1f-0.35f*aimBlend)*(0.75f+0.5f*(float)Math.random());
            pitch+=k; recoilPitchAccum+=k;
            yaw+=((float)Math.random()-0.5f)*base*1.1f;
            bloom=Math.min(1f,bloom+W_BLOOM[weaponIndex]);
            flashRoll=(float)(Math.random()*360.0);
        }

        private void damagePlayer(int damage,float srcX,float srcZ,long now) {
            if(gameOver) return;
            playerHealth=Math.max(0,playerHealth-damage);
            damageFlash=0.8f;
            lastDamageNanos=now; regenAcc=0f;
            hurtSrcX=srcX; hurtSrcZ=srcZ; hurtUntil=now+1400000000L;
            play(sndHurt,0.9f,1f); buzz(35);
            if(playerHealth==0) gameOver=true;
        }

        private void resolveEnemyShot(int i,float distance,long now) {
            enemyFlashUntil[i]=now+175000000L;
            enemyTracerUntil[i]=now+105000000L;
            enemyRecoil[i]=0.16f;
            playAt(sndEnemyShot,enemyX[i],enemyZ[i],0.9f);
            // Accuracy falls off with distance and while the player is moving.
            float chance=Math.max(0.28f,0.88f-distance*0.017f);
            float moveFactor=Math.min(1f,(float)Math.sqrt(moveX*moveX+moveY*moveY));
            chance*=1f-0.25f*moveFactor;
            if(hasClearShot(enemyX[i],enemyZ[i]) && Math.random()<chance) {
                damagePlayer(Math.max(3,Math.round((distance<13f?7:5)*EW_DMG[enemyWeapon[i]])),enemyX[i],enemyZ[i],now);
            }
        }

        private static float lerp(float a,float b,float t) { return a+(b-a)*t; }

        // ------------------------------ audio / haptics ------------------------------
        // ---------------- static textured models (.bfm): road, buildings, cars ----------------
        private static final class SPart { int vbo, count, stride, texId; boolean vcol; final float[] color=new float[4]; }
        private static final class SModel { SPart[] parts; float minX=1e9f,maxX=-1e9f,minZ=1e9f,maxZ=-1e9f; }
        private final java.util.HashMap<String,Integer> texCache = new java.util.HashMap<String,Integer>();
        private final float[] modelMvp = new float[16];
        private SModel roadModel, aptPsx, aptTower, carRusty, carWreck;

        private int cachedTexture(String name) {
            Integer id=texCache.get(name);
            if(id==null) { id=Integer.valueOf(loadAssetTexture(name)); texCache.put(name,id); }
            return id.intValue();
        }

        private SModel loadStaticModel(String file) {
            try {
                InputStream in=context.getAssets().open(file);
                byte[] bytes;
                try {
                    java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();
                    byte[] tmp=new byte[16384]; int n;
                    while((n=in.read(tmp))!=-1) out.write(tmp,0,n);
                    bytes=out.toByteArray();
                } finally { in.close(); }
                ByteBuffer data=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
                if(data.getInt()!=0x42464D31) throw new RuntimeException("bad model header: "+file);
                int count=data.getInt();
                SModel m=new SModel(); m.parts=new SPart[count];
                for(int i=0;i<count;i++) {
                    SPart p=new SPart();
                    p.count=data.getInt();
                    for(int c=0;c<4;c++) p.color[c]=data.getFloat();
                    int flags=data.getInt();
                    int nameLen=data.getInt();
                    byte[] nb=new byte[nameLen]; data.get(nb);
                    int e=0; while(e<nb.length && nb[e]!=0) e++;
                    String name=new String(nb,0,e,"UTF-8");
                    p.vcol=(flags&1)!=0; p.stride=p.vcol?11:8;
                    int floats=p.count*p.stride;
                    FloatBuffer fb=ByteBuffer.allocateDirect(floats*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
                    FloatBuffer src=data.asFloatBuffer(); src.limit(floats);
                    for(int vi=0;vi<p.count;vi++) {
                        float px=src.get(vi*p.stride), pz=src.get(vi*p.stride+2);
                        if(px<m.minX)m.minX=px; if(px>m.maxX)m.maxX=px; if(pz<m.minZ)m.minZ=pz; if(pz>m.maxZ)m.maxZ=pz;
                    }
                    src.position(0); src.limit(floats);
                    fb.put(src); fb.position(0);
                    data.position(data.position()+floats*4);
                    int[] ids=new int[1];
                    GLES20.glGenBuffers(1,ids,0);
                    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,ids[0]);
                    GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER,floats*4,fb,GLES20.GL_STATIC_DRAW);
                    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,0);
                    p.vbo=ids[0];
                    p.texId=(name.length()==0)?0:cachedTexture(name);
                    m.parts[i]=p;
                }
                return m;
            } catch(Exception e) { android.util.Log.e("BFTC_MODEL","model load failed: "+file,e); return null; }
        }

        /** Draws a static model: translate, rotate around Y (degrees), uniform scale. */
        private void drawModel(SModel m,float x,float y,float z,float yawDeg,float scale,boolean cull) {
            if(m==null) return;
            Matrix.setIdentityM(model,0);
            Matrix.translateM(model,0,x,y,z);
            if(yawDeg!=0f) Matrix.rotateM(model,0,yawDeg,0f,1f,0f);
            if(scale!=1f) Matrix.scaleM(model,0,scale,scale,scale);
            Matrix.multiplyMM(modelMvp,0,vp,0,model,0);
            double rad=Math.toRadians(yawDeg);
            float cr=(float)Math.cos(rad), sr=(float)Math.sin(rad);
            float lx=-0.38f*cr-0.42f*sr, lz=-0.38f*sr+0.42f*cr;     // world light, expressed in model space
            GLES20.glUniformMatrix4fv(mvpHandle,1,false,modelMvp,0);
            GLES20.glUniform1f(skinningHandle,0f);
            GLES20.glUniform2f(uvScaleHandle,1f,1f);
            GLES20.glUniform1f(useNormalHandle,1f);
            GLES20.glUniform3f(lightDirHandle,lx,0.82f,lz);
            if(!cull) GLES20.glDisable(GLES20.GL_CULL_FACE);
            GLES20.glEnableVertexAttribArray(positionHandle);
            GLES20.glEnableVertexAttribArray(uvHandle);
            GLES20.glEnableVertexAttribArray(normalHandle);
            for(int pass=0;pass<2;pass++) {
                for(int i=0;i<m.parts.length;i++) {
                    SPart p=m.parts[i];
                    if(p==null || p.count<=0) continue;
                    boolean alpha=p.color[3]<0.99f;
                    if(alpha!=(pass==1)) continue;
                    int stride=p.stride*4;
                    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,p.vbo);
                    GLES20.glVertexAttribPointer(positionHandle,3,GLES20.GL_FLOAT,false,stride,0);
                    GLES20.glVertexAttribPointer(uvHandle,2,GLES20.GL_FLOAT,false,stride,12);
                    GLES20.glVertexAttribPointer(normalHandle,3,GLES20.GL_FLOAT,false,stride,20);
                    if(p.vcol) {
                        GLES20.glEnableVertexAttribArray(colorAttrHandle);
                        GLES20.glVertexAttribPointer(colorAttrHandle,3,GLES20.GL_FLOAT,false,stride,32);
                        GLES20.glUniform1f(useVColorHandle,1f);
                        GLES20.glUniform1f(useTextureHandle,0f);
                        GLES20.glUniform4f(colorHandle,1f,1f,1f,1f);
                    } else {
                        GLES20.glUniform1f(useVColorHandle,0f);
                        if(p.texId!=0) {
                            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
                            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,p.texId);
                            GLES20.glUniform1i(textureHandle,0);
                            GLES20.glUniform1f(useTextureHandle,1f);
                            GLES20.glUniform4f(colorHandle,0.58f*p.color[0],0.58f*p.color[1],0.58f*p.color[2],p.color[3]);
                        } else {
                            GLES20.glUniform1f(useTextureHandle,0f);
                            GLES20.glUniform4f(colorHandle,p.color[0],p.color[1],p.color[2],p.color[3]);
                        }
                    }
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,p.count); statTris+=p.count/3;
                    if(p.vcol) GLES20.glDisableVertexAttribArray(colorAttrHandle);
                }
            }
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,0);
            GLES20.glDisableVertexAttribArray(positionHandle);
            GLES20.glDisableVertexAttribArray(uvHandle);
            GLES20.glDisableVertexAttribArray(normalHandle);
            GLES20.glUniform1f(useNormalHandle,0f);
            GLES20.glUniform1f(useVColorHandle,0f);
            GLES20.glUniform1f(useTextureHandle,0f);
            if(!cull) GLES20.glEnable(GLES20.GL_CULL_FACE);
        }

        /** Saves the current weapon's ammo and switches to another one. */
        private void switchWeapon(int to) {
            wAmmo[weaponIndex]=ammo; wReserve[weaponIndex]=reserve;
            weaponIndex=to;
            ammo=wAmmo[to]; reserve=wReserve[to];
            autoReloadAt=0L; bloom=0f; recoilPitchAccum=0f; dryClicked=false;
        }

        boolean isScoped() { return W_SCOPED[weaponIndex] && aimBlend>0.82f; }

        private void initAudio() {
            if(soundPool==null) {
                try {
                    AudioAttributes attrs=new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
                    soundPool=new SoundPool.Builder().setMaxStreams(10).setAudioAttributes(attrs).build();
                    sndShot=loadSnd("sfx_shot");
                    sndDry=loadSnd("sfx_dry");
                    sndReload=loadSnd("sfx_reload");
                    sndHit=loadSnd("sfx_hit");
                    sndHead=loadSnd("sfx_headshot");
                    sndKill=loadSnd("sfx_kill");
                    sndHurt=loadSnd("sfx_hurt");
                    sndEnemyShot=loadSnd("sfx_enemy_shot");
                    sndSwap=loadSnd("sfx_swap");
                    sndShotSniper=loadSnd("sfx_shot_sniper");
                    sndShotPistol=loadSnd("sfx_shot_pistol");
                } catch(Exception e) { soundPool=null; android.util.Log.e("BFTC_SND","SoundPool init failed",e); }
            }
            if(vibrator==null) {
                try { vibrator=(Vibrator)context.getSystemService(Context.VIBRATOR_SERVICE); } catch(Exception e) { vibrator=null; }
            }
        }

        /** Loads sfx name + .wav/.ogg/.mp3 from the assets folder; returns 0 when the file is missing. */
        private int loadSnd(String base) {
            String[] exts={".wav",".ogg",".mp3"};
            for(String ext:exts) {
                try {
                    android.content.res.AssetFileDescriptor afd=context.getAssets().openFd(base+ext);
                    int id=soundPool.load(afd,1);
                    afd.close();
                    return id;
                } catch(Exception e) { /* try the next extension */ }
            }
            android.util.Log.w("BFTC_SND","missing sound asset: "+base);
            return 0;
        }

        private void play(int id,float vol,float rate) {
            SoundPool sp=soundPool;
            if(sp==null || id==0) return;
            try { sp.play(id,vol,vol,1,0,rate); } catch(Exception e) { }
        }

        /** Positional sound: louder when close, panned left/right relative to where the player looks. */
        private void playAt(int id,float srcX,float srcZ,float baseVol) {
            SoundPool sp=soundPool;
            if(sp==null || id==0) return;
            float ex=srcX-playerX, ez=srcZ-playerZ;
            float dist=(float)Math.sqrt(ex*ex+ez*ez);
            float vol=Math.max(0.12f,Math.min(1f,1f-dist/50f))*baseVol;
            float sy=(float)Math.sin(yaw), cy=(float)Math.cos(yaw);
            float pan=(dist>0.01f)?(ex*cy+ez*sy)/dist:0f;     // -1 left ... +1 right
            float l=vol*(pan>0f?1f-0.8f*pan:1f);
            float r=vol*(pan<0f?1f+0.8f*pan:1f);
            try { sp.play(id,l,r,1,0,0.96f+0.08f*(float)Math.random()); } catch(Exception e) { }
        }

        private void buzz(int ms) {
            Vibrator v=vibrator;
            if(v==null) return;
            try {
                if(android.os.Build.VERSION.SDK_INT>=26) v.vibrate(android.os.VibrationEffect.createOneShot(ms,android.os.VibrationEffect.DEFAULT_AMPLITUDE));
                else v.vibrate(ms);
            } catch(Exception e) { }
        }

        void releaseAudio() {
            SoundPool sp=soundPool; soundPool=null;
            if(sp!=null) { try { sp.release(); } catch(Exception e) { } }
        }

        private void spawnEnvironmentImpact(float dx,float dy,float dz) {
            float best=Float.MAX_VALUE, hx=0f, hy=0f, hz=0f;
            boolean glassImpact=false;
            // Ground impact when the player aims below the horizon.
            if(dy < -0.015f) {
                float t=(0.035f-playerY)/dy;
                if(t>1.0f && t<52.0f) { best=t; hx=playerX+dx*t; hy=0.035f; hz=playerZ+dz*t; }
            }
            // Building / concrete boundary impact on either side of the street.
            if(dx>0.015f) {
                float t=(40.5f-playerX)/dx;
                if(t>1.0f && t<Math.min(52.0f,best) && playerZ+dz*t<18f && playerZ+dz*t>-1402f) { best=t; hx=40.5f; hy=playerY+dy*t; hz=playerZ+dz*t; }
            } else if(dx < -0.015f) {
                float t=(-40.5f-playerX)/dx;
                if(t>1.0f && t<Math.min(52.0f,best) && playerZ+dz*t<18f && playerZ+dz*t>-1402f) { best=t; hx=-40.5f; hy=playerY+dy*t; hz=playerZ+dz*t; }
            }
            // Approximate ray-vs-vehicle volume tests: body panels and windows return distinct hit heights.
            for(int i=0;i<parkedVehicleZ.length;i++) {
                float tx=parkedVehicleX[i]-playerX, ty=0.95f-playerY, tz=parkedVehicleZ[i]-playerZ;
                float along=tx*dx+ty*dy+tz*dz;
                if(along<1.0f || along>=best || along>52.0f) continue;
                float px=tx-dx*along, py=ty-dy*along, pz=tz-dz*along;
                if(Math.abs(px)<1.35f && Math.abs(py)<0.95f && Math.abs(pz)<2.45f) {
                    best=along; hx=playerX+dx*along; hy=playerY+dy*along; hz=playerZ+dz*along;
                    glassImpact=(hy>1.15f && hy<1.78f);
                }
            }
            if(best<Float.MAX_VALUE && hy>-0.1f && hy<10.5f) {
                if(glassImpact) spawnParticles(hx,hy,hz,5,3);
                else spawnParticles(hx,hy,hz,7,1);
                spawnParticles(hx,Math.max(0.08f,hy),hz,3,0);
            }
        }

        private boolean enemyCanOccupy(float x,float z) {
            final float r=0.38f;
            return !blocked(x-r,z) && !blocked(x+r,z) &&
                   !blocked(x,z-r) && !blocked(x,z+r);
        }

        private void updateEnemies(float dt, long now) {
            if (gameOver) return;
            for (int i=0;i<enemyHealth.length;i++) {
                if (enemyHealth[i] <= 0) continue;
                int w=enemyWeapon[i];
                float oldX = enemyX[i], oldZ = enemyZ[i];
                float dx = playerX - enemyX[i];
                float dz = playerZ - enemyZ[i];
                float distance = (float)Math.sqrt(dx*dx + dz*dz);
                float fx=dx/Math.max(0.01f,distance), fz=dz/Math.max(0.01f,distance);

                // Turn toward the player (quicker while fighting).
                float desiredYaw = (float)Math.atan2(dx, dz);
                float yawDelta = desiredYaw - enemyYaw[i];
                while (yawDelta > Math.PI) yawDelta -= (float)(Math.PI*2.0);
                while (yawDelta < -Math.PI) yawDelta += (float)(Math.PI*2.0);
                enemyYaw[i] += yawDelta * Math.min(1f, dt*7.5f);

                boolean staggered = now < enemyStaggerUntil[i];
                boolean shootingNow = now < enemyShootUntil[i];
                // Line-of-fire test is cached (5 times per second per enemy).
                if (now > enemyClearAt[i]) { if(distance<85f) enemyClear[i]=hasClearShot(enemyX[i],enemyZ[i]); enemyClearAt[i]=now+200000000L+(long)(Math.random()*120000000.0); }   // random offset: enemies no longer all test in the same frame
                boolean clear = enemyClear[i];
                float range = EW_RANGE[w];
                float pref = range*enemyPref[i];
                if (now > enemyStrafeUntil[i]) {
                    if (Math.random()<0.65) enemyStrafeDir[i]=-enemyStrafeDir[i];
                    enemyStrafeUntil[i]=now+1100000000L+(long)(Math.random()*1900000000.0);
                }
                float sd=enemyStrafeDir[i];
                float mx=0f, mz=0f, speed=1.35f;
                if (staggered || shootingNow || distance>75f) {
                    // flinching or planted while firing
                } else if (!clear) {
                    // no line of fire: close in while side-stepping to flank the cover
                    mx=fx*0.75f - fz*sd*0.65f; mz=fz*0.75f + fx*sd*0.65f; speed=1.6f;
                } else if (distance>pref+4f) {
                    mx=fx - fz*sd*0.25f; mz=fz + fx*sd*0.25f; speed=1.5f;       // advance with a weave
                } else if (distance<pref-4f) {
                    mx=-fx*0.8f - fz*sd*0.4f; mz=-fz*0.8f + fx*sd*0.4f; speed=1.2f; // back off
                } else {
                    mx=-fz*sd; mz=fx*sd; speed=1.0f;                           // strafe at fighting range
                }
                // keep some distance from other soldiers
                for (int j=0;j<enemyHealth.length;j++) {
                    if (j==i || enemyHealth[j]<=0) continue;
                    float ox=enemyX[i]-enemyX[j], oz=enemyZ[i]-enemyZ[j];
                    float od=ox*ox+oz*oz;
                    if (od<1.7f && od>0.0001f) { float k=1.2f/(float)Math.sqrt(od); mx+=ox*k*0.5f; mz+=oz*k*0.5f; }
                }
                float ml=(float)Math.sqrt(mx*mx+mz*mz);
                if (ml>0.01f) {
                    float step=speed*dt/Math.max(1f,ml);
                    float nx=enemyX[i]+mx*step, nz=enemyZ[i]+mz*step;
                    boolean mvx=false, mvz=false;
                    if (enemyCanOccupy(nx,enemyZ[i])) { enemyX[i]=nx; mvx=true; }
                    if (enemyCanOccupy(enemyX[i],nz)) { enemyZ[i]=nz; mvz=true; }
                    if (!mvx && !mvz) { enemyStrafeDir[i]=-enemyStrafeDir[i]; enemyStrafeUntil[i]=now+700000000L; }
                }

                float movedX = enemyX[i]-oldX, movedZ = enemyZ[i]-oldZ;
                float speedNow = (float)Math.sqrt(movedX*movedX + movedZ*movedZ) / Math.max(dt,0.001f);
                float moving = Math.min(1f, speedNow/1.1f);
                enemyMoveBlend[i] += (moving-enemyMoveBlend[i])*Math.min(1f,dt*7f);
                enemyWalkPhase[i] += dt * (0.25f + 0.85f*enemyMoveBlend[i]);
                enemyRecoil[i] = Math.max(0f, enemyRecoil[i]-dt*1.8f);

                // Burst fire: the shoot clip winds up, then each bullet lands on its kick frame.
                if (enemyFireAt[i] != 0L && now >= enemyFireAt[i]) {
                    enemyFireAt[i] = 0L;
                    resolveEnemyShot(i, distance, now);
                    if (enemyBurst[i] > 0) {
                        enemyBurst[i]--;
                        enemyFireAt[i] = now + (w==2 ? 360000000L : 140000000L);
                    }
                }
                if (!staggered && enemyFireAt[i]==0L && enemyBurst[i]==0 && !shootingNow && clear
                        && distance < range && now > enemyNextShot[i] && soldierClip[w][2]!=null) {
                    long clipNs=(long)(soldierClip[w][2].frames/soldierClip[w][2].fps*1e9f);
                    enemyShootUntil[i] = now + clipNs;
                    enemyFireAt[i] = now + ENEMY_AIM_TIME - 40000000L;
                    enemyBurst[i] = (w==2) ? 1 : 2;
                    enemyNextShot[i] = now + clipNs + 500000000L + (long)(Math.random()*1100000000.0);
                }
            }
        }

        // Prevent enemies from damaging the player through the main street obstacles.
        private boolean hasClearShot(float fromX, float fromZ) {
            float dx = playerX-fromX, dz = playerZ-fromZ;
            float distance = (float)Math.sqrt(dx*dx+dz*dz);
            int samples = Math.max(2, (int)(distance/0.65f));
            for (int i=1;i<samples;i++) {
                float t = i/(float)samples;
                if (blocked(fromX+dx*t, fromZ+dz*t)) return false;
            }
            return true;
        }

        private void spawnParticles(float x, float y, float z, int count, int type) {
            for (int n=0; n<count; n++) {
                int slot=-1;
                for (int i=0; i<PARTICLE_COUNT; i++) {
                    if (particleLife[i] <= 0f) { slot=i; break; }
                }
                if (slot < 0) return;
                particleType[slot]=type;
                particleX[slot]=x+(float)(Math.random()-0.5)*0.24f;
                particleY[slot]=y+(float)(Math.random()-0.5)*0.18f;
                particleZ[slot]=z+(float)(Math.random()-0.5)*0.24f;
                if (type==1) { // fast, short-lived sparks
                    particleVX[slot]=(float)(Math.random()-0.5)*3.0f;
                    particleVY[slot]=0.7f+(float)Math.random()*2.8f;
                    particleVZ[slot]=(float)(Math.random()-0.5)*3.0f;
                    particleLife[slot]=0.18f+(float)Math.random()*0.20f;
                    particleSize[slot]=0.035f+(float)Math.random()*0.035f;
                } else if (type==4) { // blood spray
                    particleVX[slot]=(float)(Math.random()-0.5)*2.2f;
                    particleVY[slot]=0.4f+(float)Math.random()*1.8f;
                    particleVZ[slot]=(float)(Math.random()-0.5)*2.2f;
                    particleLife[slot]=0.30f+(float)Math.random()*0.25f;
                    particleSize[slot]=0.03f+(float)Math.random()*0.04f;
                } else if (type==3) { // short-lived glass fragments
                    particleVX[slot]=(float)(Math.random()-0.5)*4.0f;
                    particleVY[slot]=0.4f+(float)Math.random()*2.1f;
                    particleVZ[slot]=(float)(Math.random()-0.5)*4.0f;
                    particleLife[slot]=0.32f+(float)Math.random()*0.36f;
                    particleSize[slot]=0.025f+(float)Math.random()*0.045f;
                } else if (type==2) { // soft smoke drifting upward
                    particleVX[slot]=(float)(Math.random()-0.5)*0.28f;
                    particleVY[slot]=0.18f+(float)Math.random()*0.28f;
                    particleVZ[slot]=(float)(Math.random()-0.5)*0.28f;
                    particleLife[slot]=1.1f+(float)Math.random()*0.9f;
                    particleSize[slot]=0.13f+(float)Math.random()*0.18f;
                } else { // slow ambient dust
                    particleVX[slot]=(float)(Math.random()-0.5)*0.10f;
                    particleVY[slot]=0.025f+(float)Math.random()*0.07f;
                    particleVZ[slot]=(float)(Math.random()-0.5)*0.10f;
                    particleLife[slot]=2.5f+(float)Math.random()*1.8f;
                    particleSize[slot]=0.018f+(float)Math.random()*0.025f;
                }
                particleMaxLife[slot]=particleLife[slot];
            }
        }

        private void updateParticles(float dt) {
            for (int i=0; i<PARTICLE_COUNT; i++) {
                if (particleLife[i] <= 0f) continue;
                particleLife[i]-=dt;
                if (particleLife[i] <= 0f) { particleLife[i]=0f; continue; }
                particleX[i]+=particleVX[i]*dt;
                particleY[i]+=particleVY[i]*dt;
                particleZ[i]+=particleVZ[i]*dt;
                if (particleType[i]==1 || particleType[i]==3 || particleType[i]==4) {
                    particleVY[i]-=(particleType[i]==3?9.0f:7.0f)*dt;
                    particleVX[i]*=0.992f;
                    particleVZ[i]*=0.992f;
                } else if (particleType[i]==2) {
                    particleSize[i]+=0.10f*dt;
                    particleVX[i]*=0.985f;
                    particleVZ[i]*=0.985f;
                }
            }
        }

        private void drawParticles() {
            // Transparent particles are drawn after opaque geometry without writing depth.
            GLES20.glDepthMask(false);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA,GLES20.GL_ONE_MINUS_SRC_ALPHA);
            for (int i=0; i<PARTICLE_COUNT; i++) {
                float life=particleLife[i];
                if (life<=0f) continue;
                float fade=Math.min(1f,life/Math.max(0.001f,particleMaxLife[i]));
                int type=particleType[i];
                if (type==1) {
                    float size=particleSize[i];
                    box(particleX[i],particleY[i],particleZ[i],size,size,size,sparkColor);
                } else if (type==4) {
                    float size=particleSize[i];
                    box(particleX[i],particleY[i],particleZ[i],size,size,size,bloodColor);
                } else if (type==3) {
                    float size=particleSize[i];
                    box(particleX[i],particleY[i],particleZ[i],size*0.55f,size*0.20f,size*1.8f,glassShardColor);
                } else if (type==2) {
                    particleDrawColor[0]=smokeColor[0];
                    particleDrawColor[1]=smokeColor[1];
                    particleDrawColor[2]=smokeColor[2];
                    particleDrawColor[3]=0.30f*fade;
                    sphere(particleX[i],particleY[i],particleZ[i],particleSize[i],particleSize[i]*0.82f,particleSize[i],particleDrawColor);
                } else {
                    particleDrawColor[0]=dustColor[0];
                    particleDrawColor[1]=dustColor[1];
                    particleDrawColor[2]=dustColor[2];
                    particleDrawColor[3]=dustColor[3]*fade;
                    float size=particleSize[i];
                    box(particleX[i],particleY[i],particleZ[i],size,size,size,particleDrawColor);
                }
            }
            GLES20.glDepthMask(true);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA,GLES20.GL_ONE_MINUS_SRC_ALPHA);
        }

        private void drawStreet() {
            // Wide ground slab under everything so no blue sky shows between / under the buildings.
            box(0f,-0.42f,playerZ,440f,0.6f,440f,groundCol);
            if(roadModel==null) { drawStreetLegacy(); return; }
            // 32.1 m road tiles (asphalt, curbs and sidewalks) laid end to end.
            int k0=Math.max(0,(int)Math.floor((1.95f-playerZ-105f)/32.1f));
            int k1=Math.min(44,(int)Math.ceil((1.95f-playerZ+105f)/32.1f));
            for(int k=k0;k<=k1;k++) drawModel(roadModel,0f,0f,1.95f-k*32.1f,0f,1f,true);
            // Cross streets at the junctions (outside the main road tiles).
            for(int j=0;j<5;j++) {
                float iz=-134.5f-j*285.0f;
                if(Math.abs(iz-playerZ)>118f) continue;
                for(int side=-1;side<=1;side+=2) {
                    box(side*26.4f,-0.205f,iz,31.4f,0.36f,15.0f,road);
                    for(int dx=14;dx<=38;dx+=8) box(side*dx,0.006f,iz,3.4f,0.022f,0.13f,yellow);
                    box(side*40.8f,0.02f,iz,0.25f,0.045f,15.0f,white);
                }
            }
        }

        private void drawStreetLegacy() {
            box(0,-0.22f,-692f,17f,0.4f,1420f,road);
            // Lane divider dashes
            for(int z=((int)(playerZ/8f)*8+16);z>playerZ-112f;z-=8) {
                box(0,0.005f,z,0.16f,0.025f,3.6f,yellow);
            }
            // Sidewalks and curb strips
            box(-9.2f,-0.03f,-692f,1.4f,0.28f,1420f,sidewalk);
            box(9.2f,-0.03f,-692f,1.4f,0.28f,1420f,sidewalk);
            box(-8.45f,-0.02f,-692f,0.12f,0.22f,1420f,white);
            box(8.45f,-0.02f,-692f,0.12f,0.22f,1420f,white);
            // Crosswalk at the far end
            for(int i=-5;i<=5;i++)box(i*1.35f,0.015f,-12f,0.72f,0.025f,3.2f,white);
            // Fine asphalt cracks are anchored to world coordinates, never to player position.
            int crackBase=(int)Math.floor(playerZ/18.0f);
            for(int n=-6;n<=6;n++) {
                int k=crackBase+n;
                float z=k*18.0f;
                float x=((k&1)==0?-3.7f:3.6f);
                float length=0.65f+(Math.abs(k*17)%5)*0.19f;
                box(x,0.004f,z,0.025f,0.012f,length,darkConcrete);
                box(x+0.20f,0.004f,z+length*0.22f,0.22f,0.012f,0.018f,darkConcrete);
            }
            // Five real four-way junctions connect the main avenue to lateral streets.
            for(int j=0;j<5;j++) {
                float iz=-134.5f-j*285.0f;
                if(Math.abs(iz-playerZ)>118f) continue;
                box(0,-0.205f,iz,84.0f,0.36f,15.0f,road);
                box(0,-0.035f,iz-8.15f,84.0f,0.22f,1.1f,sidewalk);
                box(0,-0.035f,iz+8.15f,84.0f,0.22f,1.1f,sidewalk);
                for(int dx=-38;dx<=38;dx+=8) box(dx,0.006f,iz,3.4f,0.022f,0.13f,yellow);
                for(int side=-1;side<=1;side+=2) {
                    for(int stripe=-5;stripe<=5;stripe++) {
                        box(side*11.0f,0.012f,iz+stripe*0.62f,0.62f,0.025f,0.34f,white);
                    }
                    box(side*40.8f,0.02f,iz,0.25f,0.045f,15.0f,white);
                }
                // Corner islands and protective bollards make each junction read as a real intersection.
                for(int side=-1;side<=1;side+=2) {
                    box(side*19.5f,0.12f,iz-9.4f,5.0f,0.22f,0.55f,concrete);
                    box(side*19.5f,0.12f,iz+9.4f,5.0f,0.22f,0.55f,concrete);
                }
            }
            // Broken lane markings and subtle road seams
            for(int z=((int)(playerZ/14f)*14+14);z>playerZ-105f;z-=14) {
                box(-2.8f,0.008f,z,0.035f,0.018f,5.0f,darkConcrete);
                box(2.8f,0.008f,z-4,0.035f,0.018f,3.5f,darkConcrete);
            }
            // Drain covers
            for(int z=((int)(playerZ/18f)*18+18);z>playerZ-105f;z-=18) {
                box(-8.0f,0.13f,z,0.55f,0.025f,0.85f,metal);
                box(8.0f,0.13f,z-7,0.55f,0.025f,0.85f,metal);
            }
        }

        // Dense but bounded road damage and debris: only the camera neighborhood is submitted.
        private void drawRoadsideDamage() {
            // Irregular hairline cracks use absolute world coordinates. They never follow the player.
            int base=(int)Math.floor(playerZ/18.0f);
            for(int n=-7;n<=7;n++) {
                int k=base+n;
                float z=k*18.0f;
                float x=((k&1)==0?-3.8f:3.5f);
                float len=0.55f+(Math.abs(k*17)%5)*0.16f;
                box(x,0.004f,z,0.022f,0.010f,len,darkConcrete);
                box(x+0.12f,0.004f,z+len*0.22f,0.18f,0.010f,0.018f,darkConcrete);
                box(x-0.08f,0.004f,z-len*0.28f,0.14f,0.010f,0.016f,darkConcrete);
            }
            // Debris remains on sidewalks, away from the drivable center of the road.
            for(int n=-6;n<=6;n++) {
                int k=base+n;
                if((k&1)!=0) continue;
                float z=k*18.0f-2.1f;
                if(isJunctionZone(z)) continue;
                float side=(k%4==0)?-1.0f:1.0f;
                float x=side*6.55f;
                box(x,0.16f,z,0.38f,0.20f,0.34f,concrete);
                box(x+side*0.22f,0.10f,z-0.24f,0.30f,0.11f,0.22f,brick);
                box(x-side*0.18f,0.12f,z+0.25f,0.23f,0.13f,0.27f,metal);
            }
        }

        /** Cheap horizontal view test: false when a bounding circle is behind or far to the side of the camera. */
        private boolean inView(float x,float z,float r) {
            float dx=x-playerX, dz=z-playerZ, d2=dx*dx+dz*dz;
            if(d2<r*r*2.25f) return true;
            float dot=dx*(float)Math.sin(yaw)-dz*(float)Math.cos(yaw);
            if(dot<-r) return false;
            return dot>0.2f*(float)Math.sqrt(d2)-r;
        }

        private boolean isJunctionZone(float z) {
            for(int j=0;j<5;j++) {
                float junction=-134.5f-j*285.0f;
                if(Math.abs(z-junction)<25.0f) return true;
            }
            return false;
        }

        private void drawBuildings() {
            if(aptPsx==null || aptTower==null) { drawBuildingsLegacy(); return; }
            for(int side=-1;side<=1;side+=2) {
                float yaw=(side<0)?0f:180f;
                for(int i=0;i<50;i++) {
                    if(i%10==5) continue;                     // open cross street
                    float z=8-i*28.5f;
                    if(Math.abs(z-playerZ)>100f) continue;
                    if(!inView(side*10.8f,z,22f)) continue;
                    if(((i*7+(side<0?0:3))%4)==1) {
                        drawModel(aptTower,side*10.8f,0f,z,yaw,1f,true);
                    } else {
                        for(int c=-1;c<=1;c++) {
                            float depth=0.25f*((i+c+2)&1);   // staggered facades avoid coplanar overlap
                            drawModel(aptPsx,side*(10.8f+depth),0f,z+c*5.95f,yaw,1f,true);
                        }
                    }
                }
            }
        }

        private void drawBuildingsLegacy() {
            for(int side=-1;side<=1;side+=2) {
                float x=side*13.0f;
                // Four building blocks per side, with layered facade geometry.
                for(int i=0;i<50;i++) {
                    float z=8-i*28.5f;
                    // Leave a full block opening every ten blocks for a traversable cross street.
                    if(i%10==5) continue;
                    float buildingDistance=Math.abs(z-playerZ);
                    if(buildingDistance>104f) continue;
                    boolean nearDetail=buildingDistance<58f;
                    float base=(i%2==0)?0.30f:0.25f;
                    float[] facade=(i%3==0)?brick:concrete;
                    box(x,5.0f,z,8.0f,10.0f,17.0f,facade);
                    box(x,10.1f,z,8.25f,0.28f,17.25f,darkConcrete);
                    box(x,0.25f,z,8.2f,0.5f,17.2f,darkConcrete);
                    // Repeated window rows, frames, sills and lintels
                    for(int row=0;row<3;row++) {
                        for(int col=0;col<3;col++) {
                            float wz=z-5.4f+col*5.3f;
                            float wy=2.7f+row*3.0f;
                            box(x-side*4.06f,wy,wz,0.08f,1.55f,1.95f,glass);
                            if(nearDetail) {
                                box(x-side*4.12f,wy+0.82f,wz,0.12f,0.10f,2.12f,metal);
                                box(x-side*4.12f,wy-0.82f,wz,0.12f,0.12f,2.12f,metal);
                                box(x-side*4.13f,wy,wz,0.13f,1.62f,0.09f,metal);
                                box(x-side*4.14f,wy,wz-0.96f,0.14f,1.62f,0.055f,metal);
                                box(x-side*4.14f,wy,wz+0.96f,0.14f,1.62f,0.055f,metal);
                            }
                        }
                    }
                    // Weathered facade scars, patched plaster and exposed service conduit.
                    if(nearDetail && i%3!=0) {
                        box(x-side*4.105f,6.15f,z-2.15f,0.035f,0.72f,0.48f,darkConcrete);
                        box(x-side*4.108f,5.72f,z-2.38f,0.038f,0.22f,0.20f,brick);
                        box(x-side*4.13f,5.0f,z+6.55f,0.075f,8.2f,0.075f,metal);
                        for(int clamp=0;clamp<3;clamp++) box(x-side*4.18f,2.0f+clamp*2.7f,z+6.55f,0.10f,0.07f,0.16f,black);
                    }
                    // Shopfront / entrance
                    box(x-side*4.12f,1.35f,z+7.0f,0.12f,2.7f,2.3f,black);
                    box(x-side*4.2f,2.8f,z+7.0f,0.18f,0.18f,2.6f,yellow);
                    // Air-conditioning units
                    if(nearDetail) for(int a=0;a<2;a++) {
                        box(x-side*4.35f,4.5f+a*2.0f,z-7.0f,0.55f,0.55f,1.0f,metal);
                        box(x-side*4.65f,4.5f+a*2.0f,z-7.0f,0.08f,0.34f,0.62f,black);
                    }
                    // Roof parapet and rooftop equipment
                    box(x,10.55f,z,8.25f,0.65f,17.25f,concrete);
                    box(x+side*1.2f,11.25f,z-2,1.1f,0.8f,1.5f,metal);
                    // Architectural modeling pass: projecting facade bands, corner pilasters and balconies.
                    if(nearDetail) for(int col=0;col<3;col++) {
                        float wz=z-5.4f+col*5.3f;
                        box(x-side*4.22f,1.65f,wz,0.22f,0.12f,2.28f,concrete);
                        box(x-side*4.22f,3.78f,wz,0.22f,0.12f,2.28f,concrete);
                    }
                    // Vertical corner trims give the flat facade real depth.
                    if(nearDetail) {
                        box(x-side*4.18f,5.15f,z-8.25f,0.24f,9.8f,0.28f,concrete);
                        box(x-side*4.18f,5.15f,z+8.25f,0.24f,9.8f,0.28f,concrete);
                    }
                    // Two shallow balcony platforms with railings on selected buildings.
                    if(nearDetail && i%2==0) {
                        for(int b=0;b<2;b++) {
                            float bz=z-3.0f+b*6.0f;
                            box(x-side*4.42f,3.35f,bz,1.0f,0.14f,2.7f,darkConcrete);
                            box(x-side*4.86f,3.78f,bz-1.25f,0.07f,0.78f,0.07f,metal);
                            box(x-side*4.86f,3.78f,bz+1.25f,0.07f,0.78f,0.07f,metal);
                            box(x-side*4.86f,4.12f,bz,0.07f,0.07f,2.55f,metal);
                        }
                    }
                    // Shop canopy and entrance frame.
                    box(x-side*4.42f,2.95f,z+7.0f,0.72f,0.16f,2.75f,(i%2==0?red:blue));
                    box(x-side*4.23f,1.35f,z+5.75f,0.18f,2.7f,0.12f,metal);
                    box(x-side*4.23f,1.35f,z+8.25f,0.18f,2.7f,0.12f,metal);
                    // Rooftop parapet caps.
                    box(x,10.92f,z-8.35f,8.35f,0.12f,0.18f,metal);
                    box(x,10.92f,z+8.35f,8.35f,0.12f,0.18f,metal);
                }
            }
        }

        private void drawProp(BSkin m,float x,float y,float z,float yawDeg,float scale) {
            if(m==null) return;
            Matrix.setIdentityM(emodel,0);
            Matrix.translateM(emodel,0,x,y,z);
            if(yawDeg!=0f) Matrix.rotateM(emodel,0,yawDeg,0f,1f,0f);
            if(scale!=1f) Matrix.scaleM(emodel,0,scale,scale,scale);
            Matrix.multiplyMM(wmvp,0,vp,0,emodel,0);
            drawSkin(m,identPose,emodel,wmvp,-0.38f,0.82f,0.42f,eyeWX,eyeWY,eyeWZ);
        }

        private static int hash(int a) { a^=a<<13; a^=a>>>17; a^=a<<5; return a&0x7fffffff; }

        /** Background buildings: neat, continuous rows (no random gaps) so no empty blue sky is visible behind the street. */
        private void drawBackdrop() {
            if(propAsia==null) return;
            for(int row=0;row<2;row++) {
                for(int side=-1;side<=1;side+=2) {
                    float innerX=(row==0)?30f:60f;
                    float cursor=48f-row*14f-((side>0)?9f:0f);
                    float yaw=(side<0)?90f:-90f;
                    for(int k=0;k<80;k++) {
                        boolean tower=(propTower!=null) && (((k+row*2+((side>0)?1:0))%3)==1);
                        float ext=tower?14.6f:27.0f, depth=tower?20.2f:25.5f;
                        float cz=cursor-ext*0.5f;
                        cursor-=ext+1.0f;
                        if(cz>playerZ+50f) continue;
                        if(cz<playerZ-110f) break;
                        if(row==0 && isJunctionZone(cz)) continue;        // keep cross streets open
                        // 2nd row is hidden behind the 1st one, so only draw it where a cross street leaves a gap
                        if(row==1 && !(isJunctionZone(cz) || isJunctionZone(cz-ext*0.5f-14f) || isJunctionZone(cz+ext*0.5f+14f))) continue;
                        float cx=side*(innerX+depth*0.5f);
                        if(!inView(cx,cz,ext*0.7f+depth*0.5f)) continue;
                        drawProp(tower?propTower:propAsia,cx,0f,cz,yaw,1f);
                    }
                }
            }
            // closing the two ends of the street
            drawProp(propAsia,-20f,0f,55f,0f,1.6f); drawProp(propTower,20f,0f,58f,180f,1.3f);
            if(playerZ<-1250f) { drawProp(propAsia,-18f,0f,-1425f,180f,1.8f); drawProp(propTower,16f,0f,-1432f,0f,1.5f); drawProp(propOld,0f,0f,-1480f,0f,1.4f); }
        }

        private void drawStreetFurniture() {
            for(int side=-1;side<=1;side+=2) {
                for(int i=0;i<96;i++) {
                    float z=10-i*14.5f, x=side*8.5f;
                    if(Math.abs(z-playerZ)>82f || isJunctionZone(z) || !inView(x,z,12f)) continue;
                    // Street lamp pole and head
                    if(propLamp!=null) {
                        if((i&1)==0) drawProp(propLamp,x,0f,z,side<0?0f:180f,1f);
                    } else {
                        box(x,2.6f,z,0.12f,5.2f,0.12f,black);
                        box(x-side*0.48f,5.15f,z,1.05f,0.12f,0.22f,metal);
                    }
                    // bollards
                    box(side*7.75f,0.55f,z-2,0.25f,1.1f,0.25f,yellow);
                    // bins and utility cabinets
                    box(side*7.4f,0.65f,z-4,0.8f,1.3f,0.8f,green);
                    box(side*7.4f,1.34f,z-4,0.85f,0.12f,0.85f,metal);
                    // Traffic sign post and sign plate
                    box(side*7.9f,1.65f,z-7,0.09f,3.3f,0.09f,metal);
                    box(side*7.9f,3.05f,z-7,0.85f,0.85f,0.12f,blue);
                    // Low concrete barriers
                    box(side*6.9f,0.48f,z-10,1.5f,0.95f,0.8f,concrete);
                    box(side*6.9f,0.98f,z-10,1.52f,0.12f,0.82f,yellow);
                }
            }
            // Scattered street clutter: crates, rubble blocks and road blocks
            for(int i=0;i<96;i++) {
                float z=4-i*14.5f;
                if(Math.abs(z-playerZ)>108f || isJunctionZone(z) || !inView(0f,z,8f)) continue;
                box((i%2==0?-6.6f:6.6f),0.55f,z,1.1f,1.1f,1.0f,(i%2==0?brick:metal));
                box((i%2==0?5.8f:-5.8f),0.22f,z-3,1.8f,0.42f,0.7f,darkConcrete);
                // Small dirt/grit patches around roadside debris.
                boxTexture((i%2==0?-7.55f:7.55f),0.125f,z-0.7f,1.05f,0.018f,1.35f,darkConcrete,texDirt);
            }
        }

        private void drawVehicles() {
            // Parked van on left
            vehicle(-5.0f,0f,-20f,blue);
            // Damaged car on right
            vehicle(5.2f,0f,-45f,red);
            // Small distant utility truck
            vehicle(-4.8f,0f,-62f,green);
            // Additional parked and damaged vehicles punctuate the extended route.
            for(int i=0;i<9;i++) {
                float vz=-145f-i*142f;
                float vx=(i%2==0)?-5.0f:5.0f;
                float[] paint=(i%3==0)?blue:((i%3==1)?red:green);
                if(Math.abs(vz-playerZ)<108f) vehicle(vx,0f,vz,paint);
            }
        }

        private void vehicle(float x,float y,float z,float[] body) {
            if(carRusty!=null && carWreck!=null) {
                int h=(int)Math.abs(Math.round(z)/7)+(x>0f?1:0);
                boolean wreck=(h%2==0);
                float yaw=((h*37)%5-2)*6f+((h%3==0)?180f:0f);
                drawModel(wreck?carWreck:carRusty,x,y,z,yaw,1f,!wreck);
                return;
            }
            // Soft contact shadow grounds the parked vehicle without a costly shadow map.
            sphere(x,y+0.035f,z,1.42f,0.035f,2.38f,contactShadowColor);
            // Main chassis, lower sill and sculpted front/rear bumpers.
            boxTexture(x,y+0.67f,z,2.28f,0.78f,4.35f,body,texVehicle);
            boxTexture(x,y+1.20f,z-0.18f,2.02f,0.58f,2.28f,body,texVehicle);
            box(x,y+0.34f,z,1.92f,0.20f,3.65f,black);
            box(x,y+0.53f,z-2.20f,2.18f,0.22f,0.18f,metal);
            box(x,y+0.53f,z+2.20f,2.18f,0.22f,0.18f,metal);
            // Hood, trunk and raised roof give the silhouette more realistic proportions.
            boxTexture(x,y+1.02f,z-1.48f,1.98f,0.20f,1.25f,body,texVehicle);
            boxTexture(x,y+1.02f,z+1.62f,1.98f,0.20f,0.92f,body,texVehicle);
            boxTexture(x,y+1.57f,z-0.10f,1.78f,0.14f,1.78f,body,texVehicle);
            // Front and rear glazing, separated from body panels.
            box(x,y+1.38f,z-1.20f,1.72f,0.48f,0.10f,glass);
            box(x,y+1.38f,z+0.88f,1.72f,0.48f,0.10f,glass);
            // Side windows and pillars on both sides.
            for(int side=-1;side<=1;side+=2) {
                box(x+side*1.02f,y+1.37f,z-0.67f,0.07f,0.43f,0.88f,glass);
                box(x+side*1.02f,y+1.37f,z+0.42f,0.07f,0.43f,0.78f,glass);
                box(x+side*1.06f,y+1.37f,z-0.13f,0.10f,0.62f,0.09f,metal);
                box(x+side*1.05f,y+0.92f,z-0.15f,0.10f,0.08f,1.82f,metal);
                // Side mirrors and door handles.
                box(x+side*1.18f,y+1.27f,z-1.05f,0.28f,0.13f,0.22f,black);
                box(x+side*1.17f,y+0.91f,z+0.28f,0.08f,0.055f,0.28f,metal);
                // Four wheels with visible hubs and tire tread bands.
                for(int end=-1;end<=1;end+=2) {
                    float wz=z+end*1.38f;
                    sphere(x+side*1.10f,y+0.36f,wz,0.22f,0.36f,0.43f,black);
                    sphere(x+side*1.245f,y+0.36f,wz,0.065f,0.20f,0.23f,metal);
                    sphere(x+side*1.285f,y+0.36f,wz,0.028f,0.105f,0.12f,white);
                }
            }
            // Headlamps, indicators, grille, tail lamps and plate.
            for(int side=-1;side<=1;side+=2) {
                box(x+side*0.72f,y+0.91f,z-2.205f,0.42f,0.24f,0.055f,windowLit);
                box(x+side*0.92f,y+0.78f,z-2.21f,0.13f,0.10f,0.055f,yellow);
                box(x+side*0.72f,y+0.90f,z+2.205f,0.38f,0.22f,0.055f,red);
            }
            box(x,y+0.83f,z-2.215f,0.72f,0.25f,0.045f,black);
            for(int k=0;k<4;k++) box(x-0.27f+k*0.18f,y+0.83f,z-2.245f,0.045f,0.20f,0.025f,metal);
            box(x,y+0.54f,z-2.235f,0.52f,0.12f,0.035f,white);
            box(x,y+0.54f,z+2.235f,0.52f,0.12f,0.035f,white);
            // Door seams and handles add readable body-panel geometry.
            for(int side=-1;side<=1;side+=2) {
                box(x+side*1.145f,y+0.91f,z-0.62f,0.025f,0.58f,0.025f,darkConcrete);
                box(x+side*1.145f,y+0.91f,z+0.72f,0.025f,0.58f,0.025f,darkConcrete);
            }
        }

        private void drawTargets() {
            if(soldierModel==null) return;
            long now = System.nanoTime();
            boolean prepared=false;
            for (int i=0;i<enemyHealth.length;i++) {
                float dx=enemyX[i]-playerX, dz=enemyZ[i]-playerZ;
                if(dx*dx+dz*dz>70f*70f) continue;
                boolean dead = enemyHealth[i] <= 0;
                if (dead && enemyDyingAt[i] == 0L) continue;
                if (dead && now-enemyDyingAt[i]>9000000000L) continue;      // old bodies vanish: saves 80k triangles each
                if (!inView(enemyX[i],enemyZ[i],3f)) continue;
                int w=enemyWeapon[i];
                float stance = 0f;
                sphere(enemyX[i],0.035f,enemyZ[i],0.48f,0.025f,0.34f,contactShadowColor);
                boolean shooting = !dead && now < enemyShootUntil[i];
                boolean flinch = !dead && now < enemyStaggerUntil[i];
                int k; float ct;
                if(dead) { k=4+enemyDeathVar[i]; ct=(now-enemyDyingAt[i])/1000000000f; }
                else if(flinch) { k=3; ct=(now-enemyStaggerStart[i])/1000000000f; }
                else if(shooting && soldierClip[w][2]!=null) { k=2; ct=(soldierClip[w][2].frames/soldierClip[w][2].fps)-(enemyShootUntil[i]-now)/1000000000f; }
                else if(enemyMoveBlend[i]>0.12f) { k=1; ct=enemyWalkPhase[i]; }
                else { k=0; ct=now/1000000000f; }
                BSkin.Clip clip=soldierClip[w][k];
                if(clip==null) continue;
                soldierModel.pose(clip,ct,enemyPose);
                // model matrix: the imported soldier looks along +Z, the game yaw faces -Z, hence +180 deg
                Matrix.setIdentityM(emodel,0);
                Matrix.translateM(emodel,0,enemyX[i],0f,enemyZ[i]);
                Matrix.rotateM(emodel,0,(float)Math.toDegrees(enemyYaw[i]),0f,1f,0f);
                Matrix.multiplyMM(wmvp,0,vp,0,emodel,0);
                // far soldiers use a 35% triangle version of the same model (same bones / animations)
                drawSkin((soldierLod!=null && dx*dx+dz*dz>12f*12f)?soldierLod:soldierModel,enemyPose,emodel,wmvp,-0.38f,0.82f,0.42f,eyeWX,eyeWY,eyeWZ);
                // weapon in the hand socket (last bone of the soldier skeleton)
                int sb=soldierModel.nBones-1;
                BSkin.toMat4(enemyPose,sb*12,sockM);
                Matrix.multiplyMM(wtmp,0,emodel,0,sockM,0);
                if(dead && ct>1.15f) dropWeaponMatrix(i,w,ct-1.15f);   // the dead soldier lets go of his weapon
                Matrix.multiplyMM(wmvp,0,vp,0,wtmp,0);
                drawSkin(eWeaponModel[w],eWeaponPose[w],wtmp,wmvp,-0.38f,0.82f,0.42f,eyeWX,eyeWY,eyeWZ);
                float[] mp=eWeaponModel[w].point("muzzle");
                if(mp!=null) {
                    float[] lp={mp[0],mp[1],mp[2],1f}, wp=tmpV4;
                    Matrix.multiplyMV(wp,0,wtmp,0,lp,0);
                    enemyMuzzleX[i]=wp[0]; enemyMuzzleY[i]=wp[1]; enemyMuzzleZ[i]=wp[2];
                }
                if (dead) continue;
                if (now < enemyTracerUntil[i]) {
                    drawEnemyTracer(enemyMuzzleX[i], enemyMuzzleY[i], enemyMuzzleZ[i], playerX, playerY-0.35f, playerZ);
                }
                if (now < enemyFlashUntil[i]) {
                    float flash = 0.75f + 0.25f*(float)Math.sin((enemyFlashUntil[i]-now)*0.00004f);
                    sphere(enemyMuzzleX[i],enemyMuzzleY[i],enemyMuzzleZ[i],0.10f*flash,0.10f*flash,0.10f*flash,yellow);
                    sphere(enemyMuzzleX[i],enemyMuzzleY[i],enemyMuzzleZ[i],0.05f*flash,0.05f*flash,0.05f*flash,white);
                }
                float ratio = enemyHealth[i] / 100f;
                box(enemyX[i], 2.10f, enemyZ[i], 0.95f, 0.075f, 0.08f, black);
                box(enemyX[i] - 0.475f + 0.475f*ratio, 2.11f, enemyZ[i],
                        0.95f*ratio, 0.045f, 0.09f, red);
            }
        }

        /** Turns wtmp (weapon in hand) into a weapon that falls and ends up lying on the ground. */
        private void dropWeaponMatrix(int i,int w,float s) {
            float fall=Math.min(1f,s/0.38f);
            float f=fall*fall*(3f-2f*fall);
            float[] mp=eWeaponModel[w].point("muzzle");
            float ax=0f,ay=0f,az=-1f;
            if(mp!=null) { float l=(float)Math.sqrt(mp[0]*mp[0]+mp[1]*mp[1]+mp[2]*mp[2]); if(l>1e-4f) { ax=mp[0]/l; ay=mp[1]/l; az=mp[2]/l; } }
            float wx=wtmp[0]*ax+wtmp[4]*ay+wtmp[8]*az, wy=wtmp[1]*ax+wtmp[5]*ay+wtmp[9]*az, wz=wtmp[2]*ax+wtmp[6]*ay+wtmp[10]*az;
            float phi=i*1.9f+0.7f; float tx=(float)Math.cos(phi), tz=(float)Math.sin(phi);
            float kx=wy*tz, ky=wz*tx-wx*tz, kz=-wy*tx;
            float sinA=(float)Math.sqrt(kx*kx+ky*ky+kz*kz), cosA=wx*tx+wz*tz;
            float[] r=dropR;
            if(sinA<1e-4f) { r[0]=1f; r[4]=1f; r[8]=1f; }
            else {
                kx/=sinA; ky/=sinA; kz/=sinA; float c=cosA/Math.max(1e-6f,(float)Math.sqrt(sinA*sinA+cosA*cosA)), sn=sinA/Math.max(1e-6f,(float)Math.sqrt(sinA*sinA+cosA*cosA)), t=1f-c;
                r[0]=t*kx*kx+c;    r[1]=t*kx*ky-sn*kz; r[2]=t*kx*kz+sn*ky;
                r[3]=t*kx*ky+sn*kz; r[4]=t*ky*ky+c;    r[5]=t*ky*kz-sn*kx;
                r[6]=t*kx*kz-sn*ky; r[7]=t*ky*kz+sn*kx; r[8]=t*kz*kz+c;
            }
            float[] col=dropCol;
            for(int j=0;j<3;j++) {
                float hx=wtmp[j*4], hy=wtmp[j*4+1], hz=wtmp[j*4+2];
                float rx=r[0]*hx+r[1]*hy+r[2]*hz, ry=r[3]*hx+r[4]*hy+r[5]*hz, rz=r[6]*hx+r[7]*hy+r[8]*hz;
                col[j*3]=hx+(rx-hx)*f; col[j*3+1]=hy+(ry-hy)*f; col[j*3+2]=hz+(rz-hz)*f;
            }
            float l0=(float)Math.sqrt(col[0]*col[0]+col[1]*col[1]+col[2]*col[2]);
            float c0x=col[0]/l0, c0y=col[1]/l0, c0z=col[2]/l0;
            float d=col[3]*c0x+col[4]*c0y+col[5]*c0z;
            float c1x=col[3]-d*c0x, c1y=col[4]-d*c0y, c1z=col[5]-d*c0z;
            float l1=(float)Math.sqrt(c1x*c1x+c1y*c1y+c1z*c1z); c1x/=l1; c1y/=l1; c1z/=l1;
            float c2x=c0y*c1z-c0z*c1y, c2y=c0z*c1x-c0x*c1z, c2z=c0x*c1y-c0y*c1x;
            float sx=wtmp[12], sy=wtmp[13], sz=wtmp[14];
            float gy=0.07f;
            float bounce=(s>0.38f)?0.05f*(float)Math.abs(Math.sin((s-0.38f)*16f))*(float)Math.exp(-(s-0.38f)*8f):0f;
            wtmp[0]=c0x; wtmp[1]=c0y; wtmp[2]=c0z;
            wtmp[4]=c1x; wtmp[5]=c1y; wtmp[6]=c1z;
            wtmp[8]=c2x; wtmp[9]=c2y; wtmp[10]=c2z;
            wtmp[12]=sx+0.35f*(float)Math.cos(phi+1.6f)*f;
            wtmp[13]=sy+(gy-sy)*fall*fall+bounce;
            wtmp[14]=sz+0.35f*(float)Math.sin(phi+1.6f)*f;
        }

        /** Draws one skinned .bsm model. pose = baked 3x4 skin matrices (nBones*12). */
        private void drawSkin(BSkin m,float[] pose,float[] modelMat,float[] mvpMat,
                              float lx,float ly,float lz,float ex,float ey,float ez) {
            if(m==null) return;
            GLES20.glUniformMatrix4fv(mvpHandle,1,false,mvpMat,0);
            GLES20.glUniformMatrix4fv(modelHandle,1,false,modelMat,0);
            GLES20.glUniform1f(useModelNormalHandle,1f);
            GLES20.glUniform1f(useNormalHandle,1f);
            GLES20.glUniform1f(useVColorHandle,0f);
            GLES20.glUniform1f(skinningHandle,1f);
            GLES20.glUniform2f(uvScaleHandle,1f,1f);
            GLES20.glUniform3f(lightDirHandle,lx,ly,lz);
            GLES20.glUniform3f(eyeHandle,ex,ey,ez);
            GLES20.glDisable(GLES20.GL_CULL_FACE);
            GLES20.glEnableVertexAttribArray(positionHandle);
            GLES20.glEnableVertexAttribArray(uvHandle);
            GLES20.glEnableVertexAttribArray(normalHandle);
            GLES20.glEnableVertexAttribArray(jointsHandle);
            GLES20.glEnableVertexAttribArray(weightsHandle);
            int[] lastMap=null;
            for(int pi=0;pi<m.parts.length;pi++) {
                BSkin.Part p=m.parts[pi];
                if(lastMap==null || !java.util.Arrays.equals(lastMap,p.map)) {   // most parts share one bone palette: upload it once
                    m.fillPalette(p,pose);
                    GLES20.glUniformMatrix4fv(bonesHandle,23,false,m.pal,0);
                    lastMap=p.map;
                }
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,p.vbo);
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER,p.ibo);
                GLES20.glVertexAttribPointer(positionHandle,3,GLES20.GL_FLOAT,false,64,0);
                GLES20.glVertexAttribPointer(uvHandle,2,GLES20.GL_FLOAT,false,64,12);
                GLES20.glVertexAttribPointer(normalHandle,3,GLES20.GL_FLOAT,false,64,20);
                GLES20.glVertexAttribPointer(jointsHandle,4,GLES20.GL_FLOAT,false,64,32);
                GLES20.glVertexAttribPointer(weightsHandle,4,GLES20.GL_FLOAT,false,64,48);
                if(p.tex!=0) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,p.tex);
                    GLES20.glUniform1i(textureHandle,0);
                    GLES20.glUniform1f(useTextureHandle,1f);
                    GLES20.glUniform4f(colorHandle,0.58f*p.color[0],0.58f*p.color[1],0.58f*p.color[2],1f);
                } else {
                    GLES20.glUniform1f(useTextureHandle,0f);
                    GLES20.glUniform4f(colorHandle,p.color[0],p.color[1],p.color[2],1f);
                }
                GLES20.glUniform2f(specHandle,p.spec,p.gloss);
                GLES20.glDrawElements(GLES20.GL_TRIANGLES,p.icount,GLES20.GL_UNSIGNED_SHORT,0); statTris+=p.icount/3;
            }
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,0);
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER,0);
            GLES20.glDisableVertexAttribArray(positionHandle);
            GLES20.glDisableVertexAttribArray(uvHandle);
            GLES20.glDisableVertexAttribArray(normalHandle);
            GLES20.glDisableVertexAttribArray(jointsHandle);
            GLES20.glDisableVertexAttribArray(weightsHandle);
            GLES20.glUniform2f(specHandle,0f,1f);
            GLES20.glUniform1f(useModelNormalHandle,0f);
            GLES20.glUniform1f(useNormalHandle,0f);
            GLES20.glUniform1f(useTextureHandle,0f);
            GLES20.glUniform1f(skinningHandle,0f);
            GLES20.glEnable(GLES20.GL_CULL_FACE);
        }

        private void drawEnemyTracer(float x1,float y1,float z1,float tx,float ty,float tz) {
            float dx=tx-x1, dy=ty-y1, dz=tz-z1;
            float distance=(float)Math.sqrt(dx*dx+dy*dy+dz*dz);
            if(distance<0.01f) return;
            float length=Math.min(3.8f,distance);
            float inv=length/distance;
            float x2=x1+dx*inv, y2=y1+dy*inv, z2=z1+dz*inv;
            float mx=(x1+x2)*0.5f, my=(y1+y2)*0.5f, mz=(z1+z2)*0.5f;
            float horizontal=(float)Math.sqrt((x2-x1)*(x2-x1)+(z2-z1)*(z2-z1));
            float yawAngle=(float)Math.toDegrees(Math.atan2(x2-x1,z2-z1));
            float pitchAngle=(float)-Math.toDegrees(Math.atan2(y2-y1,Math.max(0.001f,horizontal)));
            Matrix.setIdentityM(model,0);
            Matrix.translateM(model,0,mx,my,mz);
            Matrix.rotateM(model,0,yawAngle,0,1,0);
            Matrix.rotateM(model,0,pitchAngle,1,0,0);
            Matrix.scaleM(model,0,0.025f,0.025f,length);
            Matrix.multiplyMM(mvp,0,vp,0,model,0);
            drawCube(mvp,yellow);
        }

        // All character parts are built in local space, then turned toward the player.
        private void enemyBox(float x,float y,float z,float yaw,
                              float lx,float ly,float lz,float sx,float sy,float sz,float[] color) {
            Matrix.setIdentityM(model,0);
            Matrix.translateM(model,0,x,y,z);
            Matrix.rotateM(model,0,(float)Math.toDegrees(yaw),0,1,0);
            Matrix.translateM(model,0,0,0.92f,0);
            Matrix.rotateM(model,0,enemyFallAngleRender,0,0,1);
            Matrix.translateM(model,0,0,-0.92f,0);
            Matrix.translateM(model,0,lx,ly,lz);
            Matrix.scaleM(model,0,sx,sy,sz);
            Matrix.multiplyMM(mvp,0,vp,0,model,0);
            drawCube(mvp,color);
        }

        private void enemySphere(float x,float y,float z,float yaw,
                                 float lx,float ly,float lz,float sx,float sy,float sz,float[] color) {
            Matrix.setIdentityM(model,0);
            Matrix.translateM(model,0,x,y,z);
            Matrix.rotateM(model,0,(float)Math.toDegrees(yaw),0,1,0);
            Matrix.translateM(model,0,0,0.92f,0);
            Matrix.rotateM(model,0,enemyFallAngleRender,0,0,1);
            Matrix.translateM(model,0,0,-0.92f,0);
            Matrix.translateM(model,0,lx,ly,lz);
            Matrix.scaleM(model,0,sx,sy,sz);
            Matrix.multiplyMM(mvp,0,vp,0,model,0);
            sphereBuffer.position(0);
            GLES20.glEnableVertexAttribArray(positionHandle);
            GLES20.glVertexAttribPointer(positionHandle,3,GLES20.GL_FLOAT,false,12,sphereBuffer);
            GLES20.glUniformMatrix4fv(mvpHandle,1,false,mvp,0);
            GLES20.glUniform4fv(colorHandle,1,color,0);
            GLES20.glUniform1f(useTextureHandle,0f);
            GLES20.glDisable(GLES20.GL_CULL_FACE);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,16*24*6);
            GLES20.glEnable(GLES20.GL_CULL_FACE);
            GLES20.glDisableVertexAttribArray(positionHandle);
        }

        private void enemyLimb(float x,float y,float z,float yaw,
                               float px,float py,float pz,float length,float width,float depth,
                               float angle,float[] color) {
            Matrix.setIdentityM(model,0);
            Matrix.translateM(model,0,x,y,z);
            Matrix.rotateM(model,0,(float)Math.toDegrees(yaw),0,1,0);
            Matrix.translateM(model,0,0,0.92f,0);
            Matrix.rotateM(model,0,enemyFallAngleRender,0,0,1);
            Matrix.translateM(model,0,0,-0.92f,0);
            Matrix.translateM(model,0,px,py,pz);
            Matrix.rotateM(model,0,angle,0,0,1);
            Matrix.translateM(model,0,0,-length*0.5f,0);
            Matrix.scaleM(model,0,width,length,depth);
            Matrix.multiplyMM(mvp,0,vp,0,model,0);
            drawCube(mvp,color);
        }


        private void drawWeapon() {
            BSkin m=fpsModel[weaponIndex];
            if(m==null) return;
            if(W_SCOPED[weaponIndex] && aimBlend>0.82f) return;     // looking through the scope: HUD draws the scope view
            GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT);
            long now=System.nanoTime();
            int w=weaponIndex;
            BSkin.Clip c=fpsIdle[w]; float t=0f;
            if(reloadStartedNanos!=0L && fpsReload[w]!=null) { c=fpsReload[w]; t=(now-reloadStartedNanos)/1000000000f*W_RELOAD_SPEED[w]; }
            else if(fireAnimNanos!=0L && fpsFire[w]!=null && now-fireAnimNanos<(long)(fpsFire[w].frames/fpsFire[w].fps*1e9f)) { c=fpsFire[w]; t=(now-fireAnimNanos)/1000000000f; }
            if(c==null) return;
            m.pose(c,t,fpsPose);
            float a=aimBlend;
            float[] hip=W_HIP[w];
            float[] sight=m.point("sight");
            float ys=sight!=null?sight[1]:0.1f, zr=sight!=null?sight[2]:0f;
            float tx=lerp(hip[0],0f,a), ty=lerp(hip[1],-ys,a), tz=lerp(hip[2],-W_ADS_DIST[w]-zr,a);
            ty-=weaponSwapDip*0.45f+weaponReloadDip;
            float kick=recoil;
            tz+=kick*0.12f*(1f-0.5f*a); ty+=kick*0.03f;
            float pitch=kick*22f*(1f-0.5f*a);
            Matrix.setIdentityM(wmodel,0);
            Matrix.translateM(wmodel,0,tx,ty,tz);
            Matrix.translateM(wmodel,0,0f,0f,0.15f);
            Matrix.rotateM(wmodel,0,pitch,1f,0f,0f);
            Matrix.rotateM(wmodel,0,hip[3]*(1f-a),0f,1f,0f);
            Matrix.translateM(wmodel,0,0f,0f,-0.15f);
            float fov=72.0f-(72.0f-W_FOV[w])*aimBlend;
            Matrix.perspectiveM(wproj,0,fov,(float)screenWidth/(float)Math.max(1,screenHeight),0.02f,12f);
            Matrix.multiplyMM(wmvp,0,wproj,0,wmodel,0);
            drawSkin(m,fpsPose,wmodel,wmvp,-0.30f,0.80f,0.50f,0f,0f,0f);
            // muzzle flash at the real muzzle position (bone 0 pose applied to the bind-space point)
            float[] mz=m.point("muzzle");
            if(mz!=null && muzzle>0f) {
                float px=fpsPose[0]*mz[0]+fpsPose[1]*mz[1]+fpsPose[2]*mz[2]+fpsPose[3];
                float py=fpsPose[4]*mz[0]+fpsPose[5]*mz[1]+fpsPose[6]*mz[2]+fpsPose[7];
                float pz=fpsPose[8]*mz[0]+fpsPose[9]*mz[1]+fpsPose[10]*mz[2]+fpsPose[11];
 
                float[] lp={px,py,pz-0.03f,1f}; Matrix.multiplyMV(muzzlePos,0,wmodel,0,lp,0);
                Matrix.setIdentityM(model,0);
                Matrix.translateM(model,0,muzzlePos[0],muzzlePos[1],muzzlePos[2]);
                drawFlashSprites(flashRoll,0.26f*(0.55f+0.45f*muzzle));
            }
        }

        /** Additive star-burst sprites (texture muzzle_flash.png) instead of coloured boxes. */
        private void drawFlashSprites(float roll,float size) {
            if(texFlash==0) return;
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_ONE,GLES20.GL_ONE);
            GLES20.glDepthMask(false);
            for(int k=0;k<3;k++) {
                System.arraycopy(model,0,flashTmp,0,16);
                Matrix.rotateM(flashTmp,0,roll+k*53f,0f,0f,1f);
                float sz=size*(k==0?1f:(k==1?0.7f:0.45f));
                Matrix.scaleM(flashTmp,0,sz,sz,0.002f);
                Matrix.multiplyMM(weaponMvp,0,projection,0,flashTmp,0);
                drawCube(weaponMvp,flashCol,texFlash,1f);
            }
            GLES20.glDepthMask(true);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA,GLES20.GL_ONE_MINUS_SRC_ALPHA);
        }

        private void flashPart(float sx,float sy,float sz,float[] color) {
            System.arraycopy(model,0,flashTmp,0,16);
            Matrix.scaleM(flashTmp,0,sx,sy,sz);
            Matrix.multiplyMM(weaponMvp,0,projection,0,flashTmp,0);
            drawCube(weaponMvp,color,0,1.0f);
        }

        private FloatBuffer createSphereBuffer(int stacks,int slices) {
            float[] data = new float[stacks*slices*6*3];
            int n=0;
            for(int a=0;a<stacks;a++) {
                float v0=(float)Math.PI*a/stacks, v1=(float)Math.PI*(a+1)/stacks;
                for(int b=0;b<slices;b++) {
                    float u0=(float)(Math.PI*2*b/slices), u1=(float)(Math.PI*2*(b+1)/slices);
                    float[] p0=spherePoint(v0,u0), p1=spherePoint(v1,u0);
                    float[] p2=spherePoint(v1,u1), p3=spherePoint(v0,u1);
                    float[][] tri={p0,p1,p2,p0,p2,p3};
                    for(int k=0;k<6;k++) {
                        data[n++]=tri[k][0]; data[n++]=tri[k][1]; data[n++]=tri[k][2];
                    }
                }
            }
            ByteBuffer bb=ByteBuffer.allocateDirect(data.length*4).order(ByteOrder.nativeOrder());
            FloatBuffer fb=bb.asFloatBuffer(); fb.put(data).position(0); return fb;
        }

        private float[] spherePoint(float v,float u) {
            float sv=(float)Math.sin(v);
            return new float[]{sv*(float)Math.cos(u),(float)Math.cos(v),sv*(float)Math.sin(u)};
        }

        private void sphere(float x,float y,float z,float sx,float sy,float sz,float[] color) {
            GLES20.glUniform1f(skinningHandle,0f);
            Matrix.setIdentityM(model,0);
            Matrix.translateM(model,0,x,y,z);
            Matrix.scaleM(model,0,sx,sy,sz);
            Matrix.multiplyMM(mvp,0,vp,0,model,0);
            sphereBuffer.position(0);
            GLES20.glEnableVertexAttribArray(positionHandle);
            GLES20.glVertexAttribPointer(positionHandle,3,GLES20.GL_FLOAT,false,12,sphereBuffer);
            GLES20.glUniformMatrix4fv(mvpHandle,1,false,mvp,0);
            GLES20.glUniform4fv(colorHandle,1,color,0);
            GLES20.glUniform1f(useTextureHandle,0f);
            GLES20.glDisable(GLES20.GL_CULL_FACE);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,16*24*6);
            GLES20.glEnable(GLES20.GL_CULL_FACE);
            GLES20.glDisableVertexAttribArray(positionHandle);
        }

        private void sphereView(float x,float y,float z,float sx,float sy,float sz,float[] color) {
            Matrix.setIdentityM(model,0);
            // Screen-space weapon stabilization: head-bob affects the camera only, never the gun mesh.
            x+=-0.40f*aimBlend;
            y+=0.12f*aimBlend+recoil*0.85f;
            z+=recoil*0.70f;
            float angle=(float)Math.toRadians(weaponReloadTilt);
            float ox=x-0.43f, oy=y+0.34f;
            float tx=0.43f+ox*(float)Math.cos(angle)-oy*(float)Math.sin(angle);
            float ty=-0.34f+ox*(float)Math.sin(angle)+oy*(float)Math.cos(angle);
            Matrix.translateM(model,0,tx,ty,z);
            Matrix.scaleM(model,0,sx,sy,sz);
            Matrix.multiplyMM(weaponMvp,0,projection,0,model,0);
            sphereBuffer.position(0);
            GLES20.glEnableVertexAttribArray(positionHandle);
            GLES20.glVertexAttribPointer(positionHandle,3,GLES20.GL_FLOAT,false,12,sphereBuffer);
            GLES20.glUniformMatrix4fv(mvpHandle,1,false,weaponMvp,0);
            GLES20.glUniform4fv(colorHandle,1,color,0);
            GLES20.glUniform1f(useTextureHandle,0f);
            GLES20.glDisable(GLES20.GL_CULL_FACE);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,16*24*6);
            GLES20.glEnable(GLES20.GL_CULL_FACE);
            GLES20.glDisableVertexAttribArray(positionHandle);
        }

        private void box(float x,float y,float z,float sx,float sy,float sz,float[] color) {
            Matrix.setIdentityM(model,0);
            Matrix.translateM(model,0,x,y,z);
            Matrix.scaleM(model,0,sx,sy,sz);
            Matrix.multiplyMM(mvp,0,vp,0,model,0);
            float vLength=(sy < sx*0.22f && sy < sz*0.22f)?sz:sy;
            float repeatU=Math.max(1.0f,(float)Math.sqrt(Math.max(1.0f,sx)));
            float repeatV=Math.max(1.0f,(float)Math.sqrt(Math.max(1.0f,vLength)));
            drawCube(mvp,color,textureFor(color),repeatU,repeatV);
        }

        private void boxTexture(float x,float y,float z,float sx,float sy,float sz,float[] color,int texture) {
            Matrix.setIdentityM(model,0);
            Matrix.translateM(model,0,x,y,z);
            Matrix.scaleM(model,0,sx,sy,sz);
            Matrix.multiplyMM(mvp,0,vp,0,model,0);
            float vLength=(sy < sx*0.22f && sy < sz*0.22f)?sz:sy;
            float repeatU=Math.max(1.0f,(float)Math.sqrt(Math.max(1.0f,sx)));
            float repeatV=Math.max(1.0f,(float)Math.sqrt(Math.max(1.0f,vLength)));
            drawCube(mvp,color,texture,repeatU,repeatV);
        }

        private void viewBox(float x,float y,float z,float sx,float sy,float sz,float[] color) {
            Matrix.setIdentityM(model,0);
            // Screen-space weapon stabilization: head-bob affects the camera only, never the gun mesh.
            x+=-0.40f*aimBlend;
            y+=0.12f*aimBlend+recoil*0.85f;
            z+=recoil*0.70f;
            float angle=(float)Math.toRadians(weaponReloadTilt);
            float ox=x-0.43f, oy=y+0.34f;
            float tx=0.43f+ox*(float)Math.cos(angle)-oy*(float)Math.sin(angle);
            float ty=-0.34f+ox*(float)Math.sin(angle)+oy*(float)Math.cos(angle);
            Matrix.translateM(model,0,tx,ty,z);
            Matrix.scaleM(model,0,sx,sy,sz);
            Matrix.multiplyMM(weaponMvp,0,projection,0,model,0);
            drawCube(weaponMvp,color,textureFor(color),1.0f);
        }


        private void drawCube(float[] matrix,float[] color) {
            drawCube(matrix, color, textureFor(color), 1.0f, 1.0f);
        }

        private void drawCube(float[] matrix,float[] color,int tex,float repeat) {
            drawCube(matrix,color,tex,repeat,repeat);
        }

        private void drawCube(float[] matrix,float[] color,int tex,float repeatU,float repeatV) {
            GLES20.glUniform1f(skinningHandle,0f);
            cubeBuffer.position(0);
            GLES20.glEnableVertexAttribArray(positionHandle);
            GLES20.glEnableVertexAttribArray(uvHandle);
            GLES20.glVertexAttribPointer(positionHandle,3,GLES20.GL_FLOAT,false,20,cubeBuffer);
            cubeBuffer.position(3);
            GLES20.glVertexAttribPointer(uvHandle,2,GLES20.GL_FLOAT,false,20,cubeBuffer);
            GLES20.glUniformMatrix4fv(mvpHandle,1,false,matrix,0);
            GLES20.glUniform4fv(colorHandle,1,color,0);
            GLES20.glUniform1f(useTextureHandle,tex==0?0f:1f);
            GLES20.glUniform2f(uvScaleHandle,repeatU,repeatV);
            if(tex!=0){ GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,tex); GLES20.glUniform1i(textureHandle,0); }
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,36);
            GLES20.glDisableVertexAttribArray(positionHandle);
            GLES20.glDisableVertexAttribArray(uvHandle);
        }

        private int textureFor(float[] c) {
            if(c==asphalt || c==road) return texAsphalt;
            if(c==sidewalk) return texSidewalk;
            if(c==concrete || c==darkConcrete) return texWallConcrete;
            if(c==brick) return texBrick;
            if(c==metal || c==weapon || c==black) return texMetal;
            if(c==glass || c==windowLit) return texGlass;
            return 0;
        }

        private FloatBuffer createTexturedCubeBuffer() {
            float[] data=new float[36*5]; int n=0;
            float[][] faces={
                {-0.5f,-0.5f,0.5f, 0.5f,-0.5f,0.5f, 0.5f,0.5f,0.5f, -0.5f,0.5f,0.5f},
                {-0.5f,-0.5f,-0.5f, -0.5f,0.5f,-0.5f, 0.5f,0.5f,-0.5f, 0.5f,-0.5f,-0.5f},
                {-0.5f,0.5f,-0.5f, -0.5f,0.5f,0.5f, 0.5f,0.5f,0.5f, 0.5f,0.5f,-0.5f},
                {-0.5f,-0.5f,-0.5f, 0.5f,-0.5f,-0.5f, 0.5f,-0.5f,0.5f, -0.5f,-0.5f,0.5f},
                {0.5f,-0.5f,-0.5f, 0.5f,0.5f,-0.5f, 0.5f,0.5f,0.5f, 0.5f,-0.5f,0.5f},
                {-0.5f,-0.5f,-0.5f, -0.5f,-0.5f,0.5f, -0.5f,0.5f,0.5f, -0.5f,0.5f,-0.5f}
            };
            float[] uv={0,1, 1,1, 1,0, 0,0};
            for(float[] f:faces) {
                int[] ids={0,1,2,0,2,3};
                for(int id:ids){ data[n++]=f[id*3]; data[n++]=f[id*3+1]; data[n++]=f[id*3+2]; data[n++]=uv[id*2]; data[n++]=uv[id*2+1]; }
            }
            ByteBuffer bb=ByteBuffer.allocateDirect(data.length*4).order(ByteOrder.nativeOrder());
            FloatBuffer fb=bb.asFloatBuffer(); fb.put(data).position(0); return fb;
        }

        private int loadAssetTexture(String fileName) {
            Bitmap bitmap = null;
            try {
                InputStream input = context.getAssets().open(fileName);
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inScaled = false;
                options.inPreferredConfig = Bitmap.Config.ARGB_8888;
                bitmap = BitmapFactory.decodeStream(input, null, options);
                input.close();
            } catch (IOException e) {
                android.util.Log.e("BFTC_TEXTURE", "Missing texture in Assets: " + fileName, e);
            }

            if (bitmap == null) {
                // Keep the game running if an asset is temporarily missing; the log identifies it.
                bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
                bitmap.eraseColor(Color.MAGENTA);
            }

            int[] ids = new int[1];
            GLES20.glGenTextures(1, ids, 0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0]);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0);
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
            bitmap.recycle();
            return ids[0];
        }

        private int compile(int type,String source) {
            int sh=GLES20.glCreateShader(type);
            GLES20.glShaderSource(sh,source); GLES20.glCompileShader(sh);
            int[] ok=new int[1]; GLES20.glGetShaderiv(sh,GLES20.GL_COMPILE_STATUS,ok,0);
            if(ok[0]==0) throw new RuntimeException("Shader compile: "+GLES20.glGetShaderInfoLog(sh));
            return sh;
        }
    }


    /**
     * GLB 2.0 skinned humanoid reader for the first primitive in a file.
     * Supports joint translation, rotation and scale animation channels
     * used by the supplied character asset.
     */

    /**
     * GLB 2.0 skinned humanoid with GPU skeletal animation (23 joints).
     * Animation indices: 0=Pistol Shoot, 1=Death D, 2=Walk.
     */
    /** Skeletal model in the compact .bsm format produced by the asset converter (bones, textures, baked clips). */
    private static class BSkin {
        static final class Part { int vbo, ibo, icount, tex; int[] map; final float[] color=new float[4]; float spec, gloss; }
        static final class Clip { String name; float fps; int frames; boolean loop; float[] data; }
        int nBones;
        Part[] parts;
        Clip[] clips;
        String[] ptName; float[][] ptPos;
        final float[] pal=new float[23*16];

        Clip clip(String name) {
            for(int i=0;i<clips.length;i++) if(clips[i].name.equals(name)) return clips[i];
            return null;
        }
        float[] point(String name) {
            for(int i=0;i<ptName.length;i++) if(ptName[i].equals(name)) return ptPos[i];
            return null;
        }
        void pose(Clip c,float time,float[] out) {
            int n=nBones*12;
            if(c==null) { for(int i=0;i<n;i++) out[i]=((i%12)==0||(i%12)==5||(i%12)==10)?1f:0f; return; }
            float f=time*c.fps;
            int f0,f1;
            if(c.loop) {
                float len=c.frames;
                f=((f%len)+len)%len;
                f0=(int)f; if(f0>=c.frames) f0=c.frames-1;
                f1=(f0+1)%c.frames;
            } else {
                if(f<0f) f=0f;
                if(f>c.frames-1) f=c.frames-1;
                f0=(int)f; f1=Math.min(f0+1,c.frames-1);
            }
            float a=f-f0;
            int o0=f0*n, o1=f1*n;
            for(int i=0;i<n;i++) out[i]=c.data[o0+i]+(c.data[o1+i]-c.data[o0+i])*a;
        }
        static void toMat4(float[] pose,int o,float[] m) {
            m[0]=pose[o];   m[1]=pose[o+4]; m[2]=pose[o+8];  m[3]=0f;
            m[4]=pose[o+1]; m[5]=pose[o+5]; m[6]=pose[o+9];  m[7]=0f;
            m[8]=pose[o+2]; m[9]=pose[o+6]; m[10]=pose[o+10];m[11]=0f;
            m[12]=pose[o+3];m[13]=pose[o+7];m[14]=pose[o+11];m[15]=1f;
        }
        void fillPalette(Part p,float[] pose) {
            int k=0;
            for(;k<p.map.length && k<23;k++) {
                int o=p.map[k]*12, q=k*16;
                pal[q]=pose[o];    pal[q+1]=pose[o+4]; pal[q+2]=pose[o+8];  pal[q+3]=0f;
                pal[q+4]=pose[o+1];pal[q+5]=pose[o+5]; pal[q+6]=pose[o+9];  pal[q+7]=0f;
                pal[q+8]=pose[o+2];pal[q+9]=pose[o+6]; pal[q+10]=pose[o+10];pal[q+11]=0f;
                pal[q+12]=pose[o+3];pal[q+13]=pose[o+7];pal[q+14]=pose[o+11];pal[q+15]=1f;
            }
            for(;k<23;k++) { int o=k*16; for(int j=0;j<16;j++) pal[o+j]=(j%5==0)?1f:0f; }
        }

        private static String str(ByteBuffer d,int n) {
            byte[] b=new byte[n]; d.get(b);
            int len=0; while(len<n && b[len]!=0) len++;
            return new String(b,0,len);
        }

        static BSkin load(GameRenderer r,Context ctx,String file) throws Exception {
            java.io.InputStream in=ctx.getAssets().open(file);
            java.io.ByteArrayOutputStream bos=new java.io.ByteArrayOutputStream(1<<20);
            byte[] buf=new byte[65536]; int rd;
            while((rd=in.read(buf))>0) bos.write(buf,0,rd);
            in.close();
            ByteBuffer d=ByteBuffer.wrap(bos.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
            if(d.getInt()!=0x314D5342) throw new Exception("bad .bsm magic: "+file);
            BSkin m=new BSkin();
            m.nBones=d.getInt();
            for(int i=0;i<m.nBones;i++) { str(d,24); d.getInt(); }
            int np=d.getInt();
            m.parts=new Part[np];
            for(int pi=0;pi<np;pi++) {
                Part p=new Part();
                String tex=str(d,32);
                for(int j=0;j<4;j++) p.color[j]=d.getFloat();
                p.spec=d.getFloat(); p.gloss=d.getFloat();
                int nm=d.getInt(); p.map=new int[nm];
                for(int j=0;j<nm;j++) p.map[j]=d.getInt();
                int nv=d.getInt(), ni=d.getInt();
                FloatBuffer fb=ByteBuffer.allocateDirect(nv*64).order(ByteOrder.nativeOrder()).asFloatBuffer();
                FloatBuffer src=d.asFloatBuffer(); src.limit(nv*16); fb.put(src); fb.position(0);
                d.position(d.position()+nv*64);
                ShortBuffer sb=ByteBuffer.allocateDirect(ni*2).order(ByteOrder.nativeOrder()).asShortBuffer();
                ShortBuffer ssrc=d.asShortBuffer(); ssrc.limit(ni); sb.put(ssrc); sb.position(0);
                d.position(d.position()+ni*2+((ni&1)!=0?2:0));
                int[] ids=new int[2];
                GLES20.glGenBuffers(2,ids,0);
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,ids[0]);
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER,nv*64,fb,GLES20.GL_STATIC_DRAW);
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER,ids[1]);
                GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER,ni*2,sb,GLES20.GL_STATIC_DRAW);
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,0);
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER,0);
                p.vbo=ids[0]; p.ibo=ids[1]; p.icount=ni;
                p.tex=tex.length()>0?r.cachedTexture(tex):0;
                m.parts[pi]=p;
            }
            int nc=d.getInt();
            m.clips=new Clip[nc];
            for(int ci=0;ci<nc;ci++) {
                Clip c=new Clip();
                c.name=str(d,24); c.fps=d.getFloat(); c.frames=d.getInt(); c.loop=d.getInt()!=0;
                int cnt=c.frames*m.nBones*12;
                c.data=new float[cnt];
                FloatBuffer cf=d.asFloatBuffer(); cf.get(c.data,0,cnt);
                d.position(d.position()+cnt*4);
                m.clips[ci]=c;
            }
            int npt=d.getInt();
            m.ptName=new String[npt]; m.ptPos=new float[npt][3];
            for(int i=0;i<npt;i++) {
                m.ptName[i]=str(d,16); d.getInt();
                m.ptPos[i][0]=d.getFloat(); m.ptPos[i][1]=d.getFloat(); m.ptPos[i][2]=d.getFloat();
            }
            return m;
        }
    }
}
