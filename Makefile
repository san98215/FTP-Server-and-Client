JAVAC   := javac
JAVA    := java
SRVBIN  := FTP-Server/bin
CLIBIN  := FTP-Client/bin
SRVSRC  := FTP-Server/src/myftpserver.java
CLISRC  := FTP-Client/src/myftp.java

NPORT   ?= 2121
TPORT   ?= 2122
HOST    ?= localhost

.PHONY: all server client clean run-server run-client

all: server client

server: $(SRVBIN)/myftpserver.class

client: $(CLIBIN)/myftp.class

$(SRVBIN)/myftpserver.class: $(SRVSRC)
	mkdir -p $(SRVBIN)
	$(JAVAC) -d $(SRVBIN) $(SRVSRC)

$(CLIBIN)/myftp.class: $(CLISRC)
	mkdir -p $(CLIBIN)
	$(JAVAC) -d $(CLIBIN) $(CLISRC)

run-server: server
	$(JAVA) -cp $(SRVBIN) myftpserver $(NPORT) $(TPORT)

run-client: client
	$(JAVA) -cp $(CLIBIN) myftp $(HOST) $(NPORT) $(TPORT)

clean:
	rm -rf $(SRVBIN) $(CLIBIN)
