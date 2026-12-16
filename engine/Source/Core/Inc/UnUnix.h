/*============================================================================
	UnUnix.h: Unix system-specific declarations.

	Revision history:
		* Created by Mike Danylchuk
		* Modified for Unreal Engine standards compliance by Brandon Reinhart
============================================================================*/

// Pathnames.
#define PATH(s) appUnixPath( s )
char* appUnixPath( const char* Path );
// Same, and says from the cached directory listings whether the file is there (no system call for a miss), and whether it is a directory.
char* appUnixPathProbe( const char* Path, int* Exists, int* IsDir );
// Forget the cached listings: something was created, deleted or renamed.
void appUnixPathFlushCache();

// Networking.
DWORD appGetLocalIP( void );

// String functions.
int stricmp( const char* s, const char* t );
int strnicmp( const char* s, const char* t, int n );
char* strupr( char* s );

// Globally Unique Identifiers.
void appGetGUID( void* GUID );

/*----------------------------------------------------------------------------
	The End.
----------------------------------------------------------------------------*/


