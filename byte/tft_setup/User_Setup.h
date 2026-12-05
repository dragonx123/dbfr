// TFT_eSPI settings for the ES3C28P. Only needed if you don't already have the
// pre-configured TFT_eSPI from the board's LCDWiki data pack.
// Copy this file over Arduino/libraries/TFT_eSPI/User_Setup.h (keep a backup of the old one).
#define USER_SETUP_INFO "ES3C28P"

#define ILI9341_2_DRIVER
#define TFT_WIDTH  240
#define TFT_HEIGHT 320
#define TFT_INVERSION_ON          // this IPS panel shows wrong colours without it

#define TFT_MISO 13
#define TFT_MOSI 11
#define TFT_SCLK 12
#define TFT_CS   10
#define TFT_DC   46
#define TFT_RST  -1               // tied to the board reset
#define TFT_BL   45
#define TFT_BACKLIGHT_ON HIGH

#define USE_HSPI_PORT             // needed on ESP32-S3 with ESP32 core 3.x

#define LOAD_GLCD
#define LOAD_FONT2
#define LOAD_FONT4
#define SMOOTH_FONT

#define SPI_FREQUENCY      40000000
#define SPI_READ_FREQUENCY 16000000
