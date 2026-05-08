import java.net.*;
import java.io.*;
import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ServerSocketFactory;
import javax.net.ssl.SSLServerSocketFactory;

public class myftpserver {

	// publish fence: threadedLine/remotePath written before threadCon=true,
	// so ServerThread reading threadCon=true is guaranteed to see both fields.
	private volatile boolean threadCon = false;
	private volatile String[] threadedLine = null;
	private volatile String remotePath;

	private final String serverPath;
	private static final AtomicInteger cmdNum = new AtomicInteger(0);

	// written by TerminatorThread, read by ClientThread transfer loops
	private static final ConcurrentHashMap<Integer, Boolean> cmdID = new ConcurrentHashMap<>();
	private static final HashMap<String, String> fileStore = new HashMap<>();

	private static final int BUF_SIZE = 8192;

	public myftpserver(int nport, int tport, boolean tls) throws IOException {
		serverPath = new File(System.getProperty("user.dir")).getCanonicalPath();
		ServerSocketFactory factory = tls
			? SSLServerSocketFactory.getDefault()
			: ServerSocketFactory.getDefault();
		new ServerThread(nport, true, factory).start();
		new ServerThread(tport, false, factory).start();
	}

	private class ServerThread extends Thread {
		private Socket clientSocket = null;
		private int port;
		private boolean norm;
		private ServerSocketFactory factory;

		public ServerThread(int port, boolean norm, ServerSocketFactory factory) {
			this.port = port;
			this.norm = norm;
			this.factory = factory;
		}

		public void run() {
			try {
				ServerSocket server = factory.createServerSocket(port);
				server.setReuseAddress(true);

				if (norm) {
					String[] cmd = { "" };
					System.out.println("Locating a client...");

					while (true) {
						clientSocket = server.accept();
						if (!threadCon) {
							System.out.println("Client found");
							new ClientThread(clientSocket, cmd, false).start();
						} else {
							new ClientThread(clientSocket, threadedLine, true).start();
							threadCon = false;
						}
					}
				} else {
					System.out.println("Waiting for terminate command...");

					while (true) {
						clientSocket = server.accept();
						System.out.println("Terminate command received");
						new TerminatorThread(clientSocket).start();
					}
				}
			} catch (IOException e) {
				e.printStackTrace();
			}
		}
	}

	private class ClientThread extends Thread {
		private Socket clientSocket;
		private DataInputStream input = null;
		private DataOutputStream out = null;
		private String[] cmd = { "" };
		private String path = null;
		private boolean newThread = false;

		public ClientThread(Socket socket, String[] cmd, boolean newThread) {
			this.clientSocket = socket;
			this.newThread = newThread;
			this.cmd = cmd;
		}

		public void run() {
			try {
				input = new DataInputStream(new BufferedInputStream(clientSocket.getInputStream()));
				out = new DataOutputStream(clientSocket.getOutputStream());
				path = newThread ? remotePath : serverPath;
				String[] line = cmd;

				try {
					while (!line[0].equals("quit")) {
						if (!newThread)
							line = input.readUTF().split(" ");

						if (line.length > 2 && line[2].equals("&")) {
							// write threadedLine/remotePath before threadCon=true
							out.writeUTF(path);
							threadedLine = new String[] { line[0], line[1] };
							remotePath = path;
							threadCon = true;
							line = threadedLine;
						} else if (line.length > 1 && line[1].endsWith("&")) {
							out.writeUTF(path);
							line[1] = line[1].substring(0, line[1].length() - 1);
							threadedLine = line;
							remotePath = path;
							threadCon = true;
						} else {
							read(line);
						}

						if (newThread)
							break;
					}
				} catch (IOException ioe) {
					ioe.printStackTrace();
				}

				if (!newThread) {
					System.out.println("Closing connection");
					input.close();
					out.close();
					clientSocket.close();
				} else {
					interrupt();
				}
			} catch (IOException e) {
				e.printStackTrace();
			}
		}

		// throws IOException if resolved path escapes serverPath
		private String resolveSafe(String name) throws IOException {
			File resolved = new File(path, name).getCanonicalFile();
			String resolvedStr = resolved.getPath();
			if (!resolvedStr.equals(serverPath) &&
				!resolvedStr.startsWith(serverPath + File.separator)) {
				throw new IOException("Access denied: path escapes server root");
			}
			return resolvedStr;
		}

		public void read(String[] line) {
			try {
				if (line[0].equals("ls")) {
					ls();
				} else if (line[0].equals("cd")) {
					cd(line[1]);
				} else if (line[0].equals("mkdir")) {
					mkdir(line[1]);
				} else if (line[0].equals("get")) {
					String safePath = resolveSafe(line[1]);
					int curCmd = cmdNum.getAndIncrement();
					out.writeUTF("get");
					out.writeInt(curCmd);
					cmdID.put(curCmd, false);
					out.writeUTF(line[1]);
					get(safePath, curCmd);
				} else if (line[0].equals("put")) {
					String safePath = resolveSafe(line[1]);
					int curCmd = cmdNum.getAndIncrement();
					out.writeUTF("put");
					out.writeInt(curCmd);
					cmdID.put(curCmd, false);
					out.writeUTF(line[1]);
					put(safePath, curCmd);
				} else if (line[0].equals("pwd")) {
					pwd();
				} else if (line[0].equals("delete")) {
					delete(line[1]);
				} else if (line[0].equals("terminate")) {
					out.writeUTF(line[0]);
					out.writeInt(Integer.parseInt(line[1]));
				} else if (line[0].equals("quit")) {
					out.writeUTF(line[0]);
				} else {
					out.writeUTF("Please enter a valid command!\n");
				}
			} catch (ArrayIndexOutOfBoundsException c) {
				try {
					out.writeUTF("Error: Missing Field\n");
				} catch (IOException e) {
					e.printStackTrace();
				}
			} catch (IOException e) {
				try {
					out.writeUTF("Error: " + e.getMessage() + "\n");
				} catch (IOException ex) {
					ex.printStackTrace();
				}
			}
		}

		public void ls() {
			String message = "";
			File file = new File(path);
			String[] listFiles = file.list();
			if (listFiles != null) {
				for (String item : listFiles) {
					message += (item + "\t");
				}
			}
			try {
				out.writeUTF(message + "\n");
			} catch (IOException e) {
				e.printStackTrace();
			}
		}

		public void cd(String dir) {
			try {
				String safePath = resolveSafe(dir);
				File file = new File(safePath);
				if (file.exists() && file.isDirectory()) {
					path = safePath;
					out.writeUTF("Your working directory is now: " + path + "\n");
				} else {
					out.writeUTF("This directory does not exist, please enter valid directory!\n");
				}
			} catch (IOException e) {
				try {
					out.writeUTF("Error: " + e.getMessage() + "\n");
				} catch (IOException ex) {
					ex.printStackTrace();
				}
			}
		}

		public void mkdir(String line) {
			String fileInUse;
			try {
				fileInUse = resolveSafe(line);
			} catch (IOException e) {
				try {
					out.writeUTF("Error: " + e.getMessage() + "\n");
				} catch (IOException ex) {
					ex.printStackTrace();
				}
				return;
			}

			acquireFile(fileInUse, "mkdir");
			try {
				File dir = new File(fileInUse);
				if (!dir.exists()) {
					dir.mkdirs();
					out.writeUTF("Made " + line + "\n");
				} else {
					out.writeUTF(line + " already exists.\n");
				}
			} catch (IOException e) {
				e.printStackTrace();
			} finally {
				releaseFile(fileInUse);
			}
		}

		public void get(String safePath, int cmd) {
			acquireFile(safePath, "get");
			try {
				File file = new File(safePath);

				if (file.exists()) {
					long totalSize = file.length();
					out.writeBoolean(true);
					out.writeLong(totalSize);

					long resumeOffset = input.readLong();
					if (resumeOffset < 0 || resumeOffset > totalSize)
						resumeOffset = 0;

					FileInputStream fis = new FileInputStream(file);
					try {
						if (resumeOffset > 0)
							fis.getChannel().position(resumeOffset);

						BufferedInputStream bis = new BufferedInputStream(fis);
						byte[] buf = new byte[BUF_SIZE];
						long remaining = totalSize - resumeOffset;

						while (remaining > 0) {
							if (!cmdID.get(cmd)) {
								int chunk = (int) Math.min(buf.length, remaining);
								int read = bis.read(buf, 0, chunk);
								if (read < 0) break;
								out.write(buf, 0, read);
								remaining -= read;
							} else {
								break;
							}
						}
					} finally {
						fis.close();
					}
				} else {
					out.writeBoolean(false);
				}
			} catch (IOException ioe) {
				try {
					out.writeUTF("Error: No such File\n");
				} catch (IOException e) {
					e.printStackTrace();
				}
			} finally {
				releaseFile(safePath);
			}
		}

		// wire: exists → totalSize (client) → resumeOffset → stream bytes
		public void put(String safePath, int cmd) {
			acquireFile(safePath, "put");
			try {
				boolean fileExists = input.readBoolean();

				if (fileExists) {
					long totalSize = input.readLong();

					File dest = new File(safePath);
					long resumeOffset = dest.exists() ? dest.length() : 0;
					if (resumeOffset >= totalSize) resumeOffset = 0;
					out.writeLong(resumeOffset);

					RandomAccessFile raf = new RandomAccessFile(dest, "rw");
					try {
						raf.seek(resumeOffset);
						byte[] buf = new byte[BUF_SIZE];
						long remaining = totalSize - resumeOffset;
						boolean terminated = false;

						while (remaining > 0) {
							if (!cmdID.get(cmd)) {
								int chunk = (int) Math.min(buf.length, remaining);
								input.readFully(buf, 0, chunk);
								raf.write(buf, 0, chunk);
								remaining -= chunk;
							} else {
								terminated = true;
								break;
							}
						}

						if (terminated) {
							// partial file preserved for future resume
						} else {
							out.writeUTF("File " + dest.getName() + " has been sent.\n");
						}
					} finally {
						raf.close();
					}
				} else {
					out.writeUTF("Error: File does not exist.\n");
				}
			} catch (IOException e) {
				e.printStackTrace();
			} finally {
				releaseFile(safePath);
			}
		}

		public void pwd() {
			try {
				out.writeUTF(path + "\n");
			} catch (IOException e) {
				e.printStackTrace();
			}
		}

		public void delete(String line) {
			String fileInUse;
			try {
				fileInUse = resolveSafe(line);
			} catch (IOException e) {
				try {
					out.writeUTF("Error: " + e.getMessage() + "\n");
				} catch (IOException ex) {
					ex.printStackTrace();
				}
				return;
			}

			acquireFile(fileInUse, "delete");
			try {
				File dir = new File(fileInUse);
				if (dir.exists()) {
					deleteRecursive(dir);
					out.writeUTF("Deleted " + line + ".\n");
				} else {
					out.writeUTF("Error: File does not exist\n");
				}
			} catch (IOException e) {
				e.printStackTrace();
			} finally {
				releaseFile(fileInUse);
			}
		}

		// Must only be called while holding the fileStore monitor.
		private boolean isFileInUse(String fileInUse) {
			String status = fileStore.get(fileInUse);
			return status != null && (status.equals("delete") || status.equals("put") || status.equals("get"));
		}

		// blocks until no conflicting op holds the file, then registers this op
		private void acquireFile(String fileInUse, String op) {
			synchronized (fileStore) {
				if (isFileInUse(fileInUse))
					System.out.println("Waiting for previous command on file to finish.");
				while (isFileInUse(fileInUse)) {
					try { fileStore.wait(); } catch (InterruptedException ignored) {}
				}
				fileStore.put(fileInUse, op);
			}
		}

		private void releaseFile(String fileInUse) {
			synchronized (fileStore) {
				fileStore.remove(fileInUse);
				fileStore.notifyAll();
			}
		}

		// deletes recursively without sending protocol messages
		private void deleteRecursive(File file) {
			if (file.isDirectory()) {
				File[] contents = file.listFiles();
				if (contents != null) {
					for (File child : contents) {
						deleteRecursive(child);
					}
				}
			}
			file.delete();
		}
	}

	private class TerminatorThread extends Thread {
		private Socket terminatorSocket;
		private DataInputStream input = null;

		public TerminatorThread(Socket socket) {
			this.terminatorSocket = socket;
		}

		public void run() {
			try {
				input = new DataInputStream(new BufferedInputStream(terminatorSocket.getInputStream()));
				int cmd = input.readInt();
				cmdID.replace(cmd, true); // atomic; no locking needed
			} catch (IOException e) {
				e.printStackTrace();
			}
		}
	}

	public static void main(String[] args) {
		if (args.length < 2) {
			System.out.println("Usage: myftpserver <nport> <tport> [--tls]");
			return;
		}
		int nport = Integer.parseInt(args[0]);
		int tport = Integer.parseInt(args[1]);
		boolean tls = args.length >= 3 && args[2].equals("--tls");
		try {
			new myftpserver(nport, tport, tls);
		} catch (IOException e) {
			System.err.println("Failed to start server: " + e.getMessage());
		}
	}
}
