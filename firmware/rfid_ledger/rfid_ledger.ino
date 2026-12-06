// RFID Smart Ledger - ESP32 DevKit V1
// Standalone WiFi + In-Memory Cache + Background Sync Queue + 0.91" 128x32 OLED
// MFRC522: SS=5 SCK=18 MOSI=23 MISO=19 RST=27 (3V3 ONLY)
// OLED I2C 0x3C (128x32): SDA=25 SCL=26 (3V3 or VIN per module)
// Buzzer=4, LED=2

#include <SPI.h>
#include <Wire.h>
#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <HTTPClient.h>
#include <MFRC522.h>
#include <Adafruit_GFX.h>
#include <Adafruit_SSD1306.h>

#define SS_PIN        5
#define RST_PIN       27
#define BUZZER_PIN    4
#define LED_PIN       2
#define OLED_WIDTH    128
#define OLED_HEIGHT   32
#define OLED_ADDR     0x3C
#define OLED_SDA_PIN  25
#define OLED_SCL_PIN  26

#define MAX_STUDENTS        120
#define QUEUE_SIZE          32
#define PRIORITY_QUEUE_SIZE 16

const char* WIFI_SSID = "sanju143";
const char* WIFI_PASS = "sanju1234";

// Deployed Google Apps Script Web App URL
const char* APPS_SCRIPT_URL = "https://script.google.com/macros/s/AKfycbwwYrvci9WW6ougHhYaKUuKF1qQVjS9dVZP31TtPPKff-kgZnlA3npFSBf6z8NcoM0/exec";

const unsigned long DEBOUNCE_MS      = 3000;
const unsigned long REPLY_TIMEOUT_MS = 5000;
const unsigned long NAME_SHOW_MS     = 2000;
const unsigned long USN_SHOW_MS      = 2000;
const unsigned long LED_ON_MS        = 1000;
const unsigned long WIFI_RETRY_MS    = 20000;
const unsigned long CACHE_REFRESH_MS = 15000;

MFRC522 rfid(SS_PIN, RST_PIN);
Adafruit_SSD1306 display(OLED_WIDTH, OLED_HEIGHT, &Wire, -1);

enum State { IDLE, WAIT_REPLY, SHOW_NAME, SHOW_USN };
State state = IDLE;
unsigned long stateStart = 0;

String lastUid = "";
unsigned long lastReadMs = 0;
unsigned long lastWifiCheckMs = 0;
bool wasWifiConnected = false;
wl_status_t lastWifiStatus = WL_IDLE_STATUS;

String rxBuf = "";
String replyName = "";
String replyUsn = "";
bool replyIsErr = false;

String oledLine0 = "";
String oledLine1 = "";
int lastDisplayedQueue = -1;
int lastDisplayedCache = -1;

// ---- In-memory student cache & background sync queue ----
struct StudentCacheEntry {
  char uid[24];
  char name[32];
  char usn[24];
  bool inLab;
};

struct TapJob {
  char uid[24];
  char mode[4];     // "IN" or "OUT"
  char dateStr[12]; // yyyy-MM-dd
  char timeStr[10]; // HH:mm:ss
};

StudentCacheEntry studentCache[MAX_STUDENTS];
int studentCount = 0;
bool initialSyncDone = false;
bool forceRefreshRequested = false;
unsigned long lastSyncMs = 0;

TapJob tapQueue[QUEUE_SIZE];
int queueHead = 0;
int queueTail = 0;
int queueCount = 0;

TapJob priorityQueue[PRIORITY_QUEUE_SIZE];
int pQueueHead = 0;
int pQueueTail = 0;
int pQueueCount = 0;

// ---- Server clock anchor (Asia/Kolkata) ----
bool hasServerClock = false;
int clockYear = 2026, clockMonth = 1, clockDay = 1;
unsigned long clockBaseSec = 0;
unsigned long clockSyncMillis = 0;

SemaphoreHandle_t dataMutex = nullptr;
SemaphoreHandle_t httpMutex = nullptr;

// ---- non-blocking beeper ----
int beepsLeft = 0;
unsigned long beepLen = 0, beepGap = 0, nextToggle = 0;
bool buzzerOn = false;

// ---- non-blocking LED ----
bool ledOn = false;
unsigned long ledOffAt = 0;

void startBeeps(int count, unsigned long len, unsigned long gap) {
  beepsLeft = count;
  beepLen = len;
  beepGap = gap;
  buzzerOn = false;
  nextToggle = millis();
}

void updateBeeper() {
  if (beepsLeft <= 0) return;
  unsigned long now = millis();
  if ((long)(now - nextToggle) < 0) return;
  if (!buzzerOn) {
    digitalWrite(BUZZER_PIN, HIGH);
    buzzerOn = true;
    nextToggle = now + beepLen;
  } else {
    digitalWrite(BUZZER_PIN, LOW);
    buzzerOn = false;
    beepsLeft--;
    nextToggle = now + beepGap;
  }
}

void ledPulse() {
  digitalWrite(LED_PIN, HIGH);
  ledOn = true;
  ledOffAt = millis() + LED_ON_MS;
}

void updateLed() {
  if (ledOn && (long)(millis() - ledOffAt) >= 0) {
    digitalWrite(LED_PIN, LOW);
    ledOn = false;
  }
}

bool isScriptUrlConfigured() {
  return strncmp(APPS_SCRIPT_URL, "https://", 8) == 0;
}

// ---- Clock helpers (no NTP delay) ----
int daysInMonth(int y, int m) {
  static const int mdays[] = {31,28,31,30,31,30,31,31,30,31,30,31};
  if (m == 2 && ((y % 4 == 0 && y % 100 != 0) || (y % 400 == 0))) return 29;
  if (m < 1 || m > 12) return 30;
  return mdays[m - 1];
}

void setClockAnchorLocked(const String &dateStr, const String &timeStr) {
  if (dateStr.length() < 10 || timeStr.length() < 8) return;
  int y = dateStr.substring(0, 4).toInt();
  int m = dateStr.substring(5, 7).toInt();
  int d = dateStr.substring(8, 10).toInt();
  int hh = timeStr.substring(0, 2).toInt();
  int mm = timeStr.substring(3, 5).toInt();
  int ss = timeStr.substring(6, 8).toInt();
  if (y < 2020 || m < 1 || m > 12 || d < 1 || d > 31) return;

  clockYear = y;
  clockMonth = m;
  clockDay = d;
  clockBaseSec = (unsigned long)hh * 3600UL + (unsigned long)mm * 60UL + (unsigned long)ss;
  clockSyncMillis = millis();
  hasServerClock = true;
}

void getCurrentDateTimeLocked(char *dateBuf, size_t dateSz, char *timeBuf, size_t timeSz) {
  if (!hasServerClock) {
    dateBuf[0] = '\0';
    timeBuf[0] = '\0';
    return;
  }
  unsigned long elapsedSec = (millis() - clockSyncMillis) / 1000UL;
  unsigned long totalSec = clockBaseSec + elapsedSec;
  unsigned long extraDays = totalSec / 86400UL;
  unsigned long secOfDay = totalSec % 86400UL;

  int y = clockYear, m = clockMonth, d = clockDay;
  while (extraDays > 0) {
    d++;
    if (d > daysInMonth(y, m)) {
      d = 1;
      m++;
      if (m > 12) { m = 1; y++; }
    }
    extraDays--;
  }

  int hh = (int)(secOfDay / 3600UL);
  int mm = (int)((secOfDay % 3600UL) / 60UL);
  int ss = (int)(secOfDay % 60UL);

  snprintf(dateBuf, dateSz, "%04d-%02d-%02d", y, m, d);
  snprintf(timeBuf, timeSz, "%02d:%02d:%02d", hh, mm, ss);
}

// ---- Cache & Queue helpers ----
int findInCacheLocked(const char *uid) {
  for (int i = 0; i < studentCount; i++) {
    if (strcmp(studentCache[i].uid, uid) == 0) return i;
  }
  return -1;
}

void upsertCacheLocked(const char *uid, const char *name, const char *usn, bool inLab) {
  int idx = findInCacheLocked(uid);
  if (idx < 0) {
    if (studentCount >= MAX_STUDENTS) return;
    idx = studentCount++;
  }
  strlcpy(studentCache[idx].uid, uid, sizeof(studentCache[idx].uid));
  strlcpy(studentCache[idx].name, name, sizeof(studentCache[idx].name));
  strlcpy(studentCache[idx].usn, usn, sizeof(studentCache[idx].usn));
  studentCache[idx].inLab = inLab;
}

bool enqueueTapLocked(const char *uid, const char *mode, const char *dateStr, const char *timeStr) {
  if (queueCount >= QUEUE_SIZE) return false;
  TapJob &job = tapQueue[queueTail];
  strlcpy(job.uid, uid, sizeof(job.uid));
  strlcpy(job.mode, mode, sizeof(job.mode));
  strlcpy(job.dateStr, dateStr, sizeof(job.dateStr));
  strlcpy(job.timeStr, timeStr, sizeof(job.timeStr));
  queueTail = (queueTail + 1) % QUEUE_SIZE;
  queueCount++;
  return true;
}

bool enqueuePriorityLocked(const char *uid, const char *mode, const char *dateStr, const char *timeStr) {
  if (pQueueCount >= PRIORITY_QUEUE_SIZE) return false;
  TapJob &job = priorityQueue[pQueueTail];
  strlcpy(job.uid, uid, sizeof(job.uid));
  strlcpy(job.mode, mode, sizeof(job.mode));
  strlcpy(job.dateStr, dateStr, sizeof(job.dateStr));
  strlcpy(job.timeStr, timeStr, sizeof(job.timeStr));
  pQueueTail = (pQueueTail + 1) % PRIORITY_QUEUE_SIZE;
  pQueueCount++;
  return true;
}

// ---- OLED helpers ----
void renderOled() {
  int q = 0, c = 0;
  if (dataMutex && xSemaphoreTake(dataMutex, pdMS_TO_TICKS(20)) == pdTRUE) {
    q = pQueueCount + queueCount;
    c = studentCount;
    xSemaphoreGive(dataMutex);
  }
  lastDisplayedQueue = q;
  lastDisplayedCache = c;

  display.clearDisplay();
  display.setTextColor(SSD1306_WHITE);
  display.setTextWrap(false);

  display.setTextSize(1);
  display.setCursor(0, 0);
  if (WiFi.status() == WL_CONNECTED) {
    if (q > 0) {
      display.print(F("RFID [WiFi] Q:"));
      display.println(q);
    } else {
      display.println(F("RFID [WiFi] Ready"));
    }
  } else {
    if (q > 0) {
      display.print(F("RFID [NoWiFi] Q:"));
      display.println(q);
    } else {
      display.println(F("RFID [NoWiFi]"));
    }
  }
  display.drawLine(0, 9, OLED_WIDTH - 1, 9, SSD1306_WHITE);

  display.setCursor(0, 12);
  display.println(oledLine0);

  display.setCursor(0, 23);
  display.println(oledLine1);

  display.display();
}

void showIdle() {
  int c = 0;
  bool synced = false;
  if (dataMutex && xSemaphoreTake(dataMutex, pdMS_TO_TICKS(20)) == pdTRUE) {
    c = studentCount;
    synced = initialSyncDone;
    xSemaphoreGive(dataMutex);
  }

  if (!isScriptUrlConfigured()) {
    oledLine0 = "Set Script URL";
    oledLine1 = "Serial mode ready";
  } else if (WiFi.status() != WL_CONNECTED && c == 0) {
    oledLine0 = "Connecting WiFi...";
    oledLine1 = String(WIFI_SSID) + " (st=" + String((int)WiFi.status()) + ")";
  } else if (WiFi.status() == WL_CONNECTED && !synced && c == 0) {
    oledLine0 = "Syncing Sheet...";
    oledLine1 = "Loading students";
  } else {
    oledLine0 = "Tap your card";
    oledLine1 = "Cached: " + String(c);
  }
  renderOled();
}

void setState(State s) {
  state = s;
  stateStart = millis();
}

// ---- HTTPS helpers (always guarded by httpMutex) ----
bool httpGetText(const String &url, String &outBody, int &outCode) {
  outBody = "";
  outCode = -1;
  if (WiFi.status() != WL_CONNECTED) return false;
  if (xSemaphoreTake(httpMutex, pdMS_TO_TICKS(10000)) != pdTRUE) return false;

  WiFiClientSecure client;
  client.setInsecure();
  HTTPClient http;
  http.setFollowRedirects(HTTPC_STRICT_FOLLOW_REDIRECTS);
  http.setTimeout(9000);

  bool ok = false;
  if (http.begin(client, url)) {
    outCode = http.GET();
    if (outCode == HTTP_CODE_OK) {
      outBody = http.getString();
      outBody.trim();
      ok = true;
    }
    http.end();
  }
  xSemaphoreGive(httpMutex);
  return ok;
}

bool syncFromSheet() {
  if (!isScriptUrlConfigured() || WiFi.status() != WL_CONNECTED) return false;
  String body;
  int code = -1;
  String url = String(APPS_SCRIPT_URL) + "?action=sync";
  if (!httpGetText(url, body, code)) {
    Serial.print("Sync HTTP failed code=");
    Serial.println(code);
    return false;
  }

  if (xSemaphoreTake(dataMutex, pdMS_TO_TICKS(100)) != pdTRUE) return false;
  if (pQueueCount > 0 || queueCount > 0) {
    // Do not overwrite local inLab state while taps are still pending upload.
    xSemaphoreGive(dataMutex);
    return false;
  }

  int newCount = 0;
  int pos = 0;
  while (pos < (int)body.length()) {
    int nl = body.indexOf('\n', pos);
    String line = (nl < 0) ? body.substring(pos) : body.substring(pos, nl);
    pos = (nl < 0) ? body.length() : nl + 1;
    line.trim();
    if (line.length() == 0) continue;

    if (line.startsWith("TIME|")) {
      int p1 = line.indexOf('|', 5);
      if (p1 > 5) {
        setClockAnchorLocked(line.substring(5, p1), line.substring(p1 + 1));
      }
    } else if (line.startsWith("STU|") && newCount < MAX_STUDENTS) {
      int p1 = line.indexOf('|', 4);
      int p2 = (p1 > 0) ? line.indexOf('|', p1 + 1) : -1;
      int p3 = (p2 > 0) ? line.indexOf('|', p2 + 1) : -1;
      if (p1 > 4 && p2 > p1 && p3 > p2) {
        String u = line.substring(4, p1);
        String n = line.substring(p1 + 1, p2);
        String usn = line.substring(p2 + 1, p3);
        String flag = line.substring(p3 + 1);
        u.trim(); n.trim(); usn.trim(); flag.trim();
        if (u.length() > 0) {
          strlcpy(studentCache[newCount].uid, u.c_str(), sizeof(studentCache[newCount].uid));
          strlcpy(studentCache[newCount].name, n.c_str(), sizeof(studentCache[newCount].name));
          strlcpy(studentCache[newCount].usn, usn.c_str(), sizeof(studentCache[newCount].usn));
          studentCache[newCount].inLab = (flag == "1");
          newCount++;
        }
      }
    }
  }

  studentCount = newCount;
  initialSyncDone = true;
  lastSyncMs = millis();
  xSemaphoreGive(dataMutex);

  Serial.print("Synced students to RAM: ");
  Serial.println(newCount);
  return true;
}

// ---- Background FreeRTOS worker on Core 0 ----
void syncWorkerTask(void *param) {
  for (;;) {
    if (isScriptUrlConfigured() && WiFi.status() == WL_CONNECTED) {
      bool needInitialSync = false;
      bool hasJob = false;
      bool jobIsPriority = false;
      TapJob job;
      bool needPeriodicRefresh = false;

      if (xSemaphoreTake(dataMutex, pdMS_TO_TICKS(50)) == pdTRUE) {
        needInitialSync = !initialSyncDone;
        if (pQueueCount > 0) {
          job = priorityQueue[pQueueHead];
          hasJob = true;
          jobIsPriority = true;
        } else if (queueCount > 0) {
          job = tapQueue[queueHead];
          hasJob = true;
        } else if (initialSyncDone && (forceRefreshRequested || (millis() - lastSyncMs >= CACHE_REFRESH_MS))) {
          needPeriodicRefresh = true;
          forceRefreshRequested = false;
        }
        xSemaphoreGive(dataMutex);
      }

      if (needInitialSync) {
        syncFromSheet();
        vTaskDelay(pdMS_TO_TICKS(100));
        continue;
      }

      if (hasJob) {
        String url = String(APPS_SCRIPT_URL) + "?uid=" + String(job.uid) + "&mode=" + String(job.mode);
        if (strlen(job.dateStr) > 0 && strlen(job.timeStr) > 0) {
          url += "&date=" + String(job.dateStr) + "&time=" + String(job.timeStr);
        }
        String resp;
        int code = -1;
        if (httpGetText(url, resp, code)) {
          if (xSemaphoreTake(dataMutex, pdMS_TO_TICKS(50)) == pdTRUE) {
            if (jobIsPriority) {
              pQueueHead = (pQueueHead + 1) % PRIORITY_QUEUE_SIZE;
              pQueueCount--;
            } else {
              queueHead = (queueHead + 1) % QUEUE_SIZE;
              queueCount--;
            }
            lastSyncMs = millis();
            xSemaphoreGive(dataMutex);
          }
          Serial.print("Queue synced [");
          Serial.print(job.mode);
          Serial.print("]: ");
          Serial.println(resp);
          vTaskDelay(pdMS_TO_TICKS(50));
          continue;
        } else {
          Serial.print("Queue retry later, HTTP code=");
          Serial.println(code);
          vTaskDelay(pdMS_TO_TICKS(2000));
          continue;
        }
      }

      if (needPeriodicRefresh) {
        syncFromSheet();
      }
    }
    vTaskDelay(pdMS_TO_TICKS(100));
  }
}

// ---- reply handling ----
void handleReply(const String &line) {
  int p1 = line.indexOf('|');
  int p2 = (p1 >= 0) ? line.indexOf('|', p1 + 1) : -1;
  int p3 = (p2 >= 0) ? line.indexOf('|', p2 + 1) : -1;

  String status = "ERR";
  replyName = "Bad Reply";
  replyUsn = "N/A";

  if (p1 > 0 && p2 > p1 && p3 < 0) {
    status = line.substring(0, p1);
    replyName = line.substring(p1 + 1, p2);
    replyUsn = line.substring(p2 + 1);
    status.trim(); replyName.trim(); replyUsn.trim();
    if (status != "IN" && status != "OUT" && status != "ERR") status = "ERR";
  }

  if (status == "IN") {
    replyIsErr = false;
    oledLine0 = "Welcome";
    startBeeps(1, 120, 0);
    ledPulse();
  } else if (status == "OUT") {
    replyIsErr = false;
    oledLine0 = "Goodbye";
    startBeeps(2, 120, 120);
  } else {
    replyIsErr = true;
    oledLine0 = "Access Denied";
    startBeeps(1, 800, 0);
  }
  oledLine1 = replyName.substring(0, 21);
  renderOled();
  setState(SHOW_NAME);
}

void readSerial() {
  while (Serial.available() > 0) {
    char c = (char)Serial.read();
    if (c == '\r') continue;
    if (c == '\n') {
      String line = rxBuf;
      rxBuf = "";
      line.trim();
      if (line.length() > 0 && state == WAIT_REPLY) handleReply(line);
      return;
    }
    if (rxBuf.length() < 96) rxBuf += c;
    else rxBuf = "";
  }
}

void lookupFirstTimeInSheet(const String &uid) {
  if (WiFi.status() != WL_CONNECTED) {
    oledLine0 = "No WiFi";
    oledLine1 = "Card not cached";
    renderOled();
    startBeeps(1, 800, 0);
    replyIsErr = true;
    setState(SHOW_USN);
    return;
  }

  String payload;
  int code = -1;
  String url = String(APPS_SCRIPT_URL) + "?uid=" + uid;
  if (httpGetText(url, payload, code)) {
    handleReply(payload);
    // If valid student found in Google Sheet, cache them so next tap is instant!
    int p1 = payload.indexOf('|');
    int p2 = (p1 >= 0) ? payload.indexOf('|', p1 + 1) : -1;
    if (p1 > 0 && p2 > p1) {
      String st = payload.substring(0, p1);
      String nm = payload.substring(p1 + 1, p2);
      String usn = payload.substring(p2 + 1);
      st.trim(); nm.trim(); usn.trim();
      if (st == "IN" || st == "OUT") {
        if (xSemaphoreTake(dataMutex, pdMS_TO_TICKS(50)) == pdTRUE) {
          upsertCacheLocked(uid.c_str(), nm.c_str(), usn.c_str(), st == "IN");
          xSemaphoreGive(dataMutex);
        }
      }
    }
  } else {
    oledLine0 = "HTTP Error " + String(code);
    oledLine1 = "Check Script";
    renderOled();
    startBeeps(1, 800, 0);
    replyIsErr = true;
    setState(SHOW_USN);
  }
}

// ---- card reading ----
String uidToHex() {
  String s = "";
  for (byte i = 0; i < rfid.uid.size; i++) {
    char buf[3];
    snprintf(buf, sizeof(buf), "%02X", rfid.uid.uidByte[i]);
    s += buf;
  }
  s.toUpperCase();
  return s;
}

void readCard() {
  if (!rfid.PICC_IsNewCardPresent()) return;
  if (!rfid.PICC_ReadCardSerial()) return;

  String uid = uidToHex();
  rfid.PICC_HaltA();
  rfid.PCD_StopCrypto1();

  unsigned long now = millis();
  if (uid == lastUid && (now - lastReadMs) < DEBOUNCE_MS) return;
  lastUid = uid;
  lastReadMs = now;

  rxBuf = "";
  Serial.print("UID:");
  Serial.print(uid);
  Serial.print("\n");

  if (!isScriptUrlConfigured()) {
    oledLine0 = "Checking...";
    oledLine1 = uid;
    renderOled();
    setState(WAIT_REPLY);
    return;
  }

  // Fast in-memory check first!
  bool foundInCache = false;
  bool isSynced = false;
  String replyLine = "";
  if (xSemaphoreTake(dataMutex, pdMS_TO_TICKS(50)) == pdTRUE) {
    isSynced = initialSyncDone;
    int idx = findInCacheLocked(uid.c_str());
    if (idx >= 0) {
      foundInCache = true;
      bool nextInLab = !studentCache[idx].inLab;
      studentCache[idx].inLab = nextInLab;
      const char *mode = nextInLab ? "IN" : "OUT";

      char dateBuf[12], timeBuf[10];
      getCurrentDateTimeLocked(dateBuf, sizeof(dateBuf), timeBuf, sizeof(timeBuf));
      if (!enqueueTapLocked(uid.c_str(), mode, dateBuf, timeBuf)) {
        Serial.println("Queue full; tap dropped from sync queue!");
      }
      replyLine = String(mode) + "|" + String(studentCache[idx].name) + "|" + String(studentCache[idx].usn);
    } else if (isSynced) {
      // High-priority queue: log unknown card event in Google Sheet ahead of normal IN/OUT updates.
      char dateBuf[12], timeBuf[10];
      getCurrentDateTimeLocked(dateBuf, sizeof(dateBuf), timeBuf, sizeof(timeBuf));
      if (!enqueuePriorityLocked(uid.c_str(), "UNK", dateBuf, timeBuf)) {
        Serial.println("Priority queue full; unknown card log dropped!");
      }
      forceRefreshRequested = true;
    }
    xSemaphoreGive(dataMutex);
  }

  if (foundInCache) {
    // Instant local response (<5ms); Core 0 queue task updates Google Sheets asynchronously!
    handleReply(replyLine);
  } else if (isSynced) {
    // Cache is loaded: unknown cards reject immediately (<5ms).
    handleReply("ERR|Unknown Card|N/A");
  } else {
    // Initial sync not finished yet: query Google Sheet live and cache if registered.
    oledLine0 = "Checking Sheet...";
    oledLine1 = uid;
    renderOled();
    lookupFirstTimeInSheet(uid);
  }
}

void updateWifi() {
  wl_status_t st = WiFi.status();
  bool connected = (st == WL_CONNECTED);
  if (connected != wasWifiConnected || (!connected && st != lastWifiStatus)) {
    wasWifiConnected = connected;
    lastWifiStatus = st;
    if (connected) {
      Serial.print("WiFi connected, IP=");
      Serial.println(WiFi.localIP());
    } else {
      Serial.print("WiFi status=");
      Serial.println((int)st);
    }
    if (state == IDLE) showIdle();
  }
  unsigned long now = millis();
  if (!connected && (now - lastWifiCheckMs >= WIFI_RETRY_MS)) {
    lastWifiCheckMs = now;
    Serial.println("Retrying WiFi.begin...");
    WiFi.begin(WIFI_SSID, WIFI_PASS);
  }
}

// ---- state machine ----
void updateState() {
  unsigned long now = millis();
  switch (state) {
    case IDLE: {
      int q = 0, c = 0;
      if (dataMutex && xSemaphoreTake(dataMutex, pdMS_TO_TICKS(10)) == pdTRUE) {
        q = pQueueCount + queueCount;
        c = studentCount;
        xSemaphoreGive(dataMutex);
      }
      if (q != lastDisplayedQueue || c != lastDisplayedCache) {
        showIdle();
      }
      readCard();
      break;
    }

    case WAIT_REPLY:
      if (now - stateStart >= REPLY_TIMEOUT_MS) {
        oledLine0 = "No response";
        oledLine1 = "Check PC";
        renderOled();
        startBeeps(1, 800, 0);
        replyIsErr = true;
        replyUsn = "N/A";
        setState(SHOW_USN);
      }
      break;

    case SHOW_NAME:
      if (now - stateStart >= NAME_SHOW_MS) {
        if (replyIsErr) {
          showIdle();
          setState(IDLE);
        } else {
          oledLine1 = replyUsn.substring(0, 21);
          renderOled();
          setState(SHOW_USN);
        }
      }
      break;

    case SHOW_USN:
      if (now - stateStart >= USN_SHOW_MS) {
        showIdle();
        setState(IDLE);
      }
      break;
  }
}

void setup() {
  Serial.begin(9600);
  pinMode(BUZZER_PIN, OUTPUT);
  pinMode(LED_PIN, OUTPUT);
  digitalWrite(BUZZER_PIN, LOW);
  digitalWrite(LED_PIN, LOW);

  dataMutex = xSemaphoreCreateMutex();
  httpMutex = xSemaphoreCreateMutex();

  Wire.begin(OLED_SDA_PIN, OLED_SCL_PIN);
  display.begin(SSD1306_SWITCHCAPVCC, OLED_ADDR);

  SPI.begin(18, 19, 23, SS_PIN);
  rfid.PCD_Init();

  WiFi.mode(WIFI_STA);
  WiFi.persistent(false);
  WiFi.setAutoReconnect(true);
  WiFi.begin(WIFI_SSID, WIFI_PASS);
  lastWifiCheckMs = millis();

  xTaskCreatePinnedToCore(
    syncWorkerTask,
    "SheetSyncTask",
    10240,
    nullptr,
    1,
    nullptr,
    0
  );

  ledPulse();
  showIdle();
  setState(IDLE);
}

void loop() {
  updateWifi();
  readSerial();
  updateState();
  updateBeeper();
  updateLed();
}
