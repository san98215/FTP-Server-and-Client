import java.net.*;
import java.io.*;
import java.util.HashMap;

public class myftpserver {

	private String[] threadedLine = null;
	private boolean threadCon = false;
	private static int cmdNum = 0;
	private final String serverPath = new File(System.getProperty("user.dir")).getAbsolutePath();
	private String remotePath;
	private static HashMap<Integer, Boolean> cmdID = new HashMap<>();
	private static HashMap<String, String> fileStore = new HashMap<>();

	public myftpserver(int nport, int tport) {
		new ServerThread(nport, true).start();
		new ServerThread(tport, false).start();
	}

	private class ServerThread extends Thread {
		private Socket clientSocket = null;
		private int port;
		private boolean norm;

		public ServerThread(int port, boolean norm) {
			this.port = port;
			this.norm = norm;
		}

		public void run() {
			try {
				ServerSocket server = new ServerSocket(port);
				server.setReuseAddress(true);

				if (norm) {
					String[] cmd = { "" };
					System.out.println("Locating a client...");

					while (true) {
						clientSocket = server.accept();
						synchronized (this) {
							if (!threadCon) {
								System.out.println("Client found");
								new ClientThread(clientSocket, cmd, false).start();
							} else {
								new ClientThread(clientSocket, threadedLine, true).start();
								threadCon = false;
							}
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
						synchronized (this) {
							if (!newThread)
								line = input.readUTF().split(" ");

							if (line.length > 2 && line[2].equals("&")) {
								threadCon = true;
								out.writeUTF(path);
								line = new String[] { line[0], line[1] };
								threadedLine = line;
								remotePath = path;
							} else if (line.length > 1 && line[1].endsWith("&")) {
								threadCon = true;
								out.writeUTF(path);
								line[1] = line[1].substring(0, line[1].length() - 1);
								threadedLine = line;
								remotePath = path;
							} else {
								read(line);
							}

							if (newThread)
								break;
						}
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

		public synchronized void read(String[] line) {
			try {
				if (line[0].equals("ls")) {
					ls();
				} else if (line[0].equals("cd")) {
					cd(line[1]);
				} else if (line[0].equals("mkdir")) {
					mkdir(line[1]);
				} else if (line[0].equals("get")) {
					int curCmd = cmdNum;
					out.writeUTF("get");
					out.writeInt(cmdNum);
					cmdID.put(cmdNum, false);
					cmdNum++;
					out.writeUTF(line[1]);
					get(line[1], curCmd);
				} else if (line[0].equals("put")) {
					int curCmd = cmdNum;
					out.writeUTF("put");
					out.writeInt(cmdNum);
					cmdID.put(cmdNum, false);
					cmdNum++;
					out.writeUTF(line[1]);
					put(line[1], curCmd);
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
				e.printStackTrace();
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
				synchronized (this) {
					out.writeUTF(message + "\n");
				}
			} catch (IOException e) {
				e.printStackTrace();
			}
		}

		public void cd(String dir) {
			File start = new File(path);

			if (dir.contains("..")) {
				path = start.getParent();
				if (dir.equals("..")) {
					dir = "";
				} else {
					dir = dir.substring(dir.indexOf('/') + 1, dir.length());
				}
			}

			File file = new File(path + "/" + dir);

			try {
				if (file.exists()) {
					path = file.getAbsolutePath();
					synchronized (this) {
						out.writeUTF("Your working directory is now: " + path + "\n");
					}
				} else {
					synchronized (this) {
						out.writeUTF("This directory does not exist, please enter valid directory!\n");
					}
				}
			} catch (IOException e) {
				e.printStackTrace();
			}
		}

		public void mkdir(String line) {
			File dir = new File(path + "/" + line);
			String fileInUse = dir.getAbsolutePath();

			synchronized (this) {
				acquireFile(fileInUse, "mkdir");
			}

			try {
				if (!dir.exists()) {
					dir.mkdirs();
					synchronized (this) {
						out.writeUTF("Made " + line + "\n");
					}
				} else {
					synchronized (this) {
						out.writeUTF(line + " already exists.\n");
					}
				}
			} catch (IOException e) {
				e.printStackTrace();
			}

			synchronized (this) {
				releaseFile(fileInUse);
			}
		}

		public synchronized void get(String line, int cmd) {
			try {
				File file = new File(path + "/" + line);
				String fileInUse = file.getAbsolutePath();

				acquireFile(fileInUse, "get");

				if (file.exists()) {
					out.writeBoolean(true);
					byte[] bytes = new byte[(int) file.length()];
					out.writeInt(bytes.length);
					DataInputStream dis = new DataInputStream(new BufferedInputStream(new FileInputStream(file)));
					int offset = 0;
					int end = 0;

					while (offset < bytes.length) {
						if (!cmdID.get(cmd)) {
							end = ((offset + 1000) < bytes.length) ? 1000 : bytes.length - offset;
							dis.readFully(bytes, offset, end);
							out.write(bytes, offset, end);
							offset += end;
						} else {
							bytes = null;
							break;
						}
					}
					dis.close();
				} else {
					out.writeBoolean(false);
				}

				releaseFile(fileInUse);
			} catch (IOException ioe) {
				try {
					out.writeUTF("Error: No such File\n");
				} catch (IOException e) {
					e.printStackTrace();
				}
			}
		}

		public synchronized void put(String src, int cmd) {
			try {
				String fileInUse = new File(path + "/" + src).getAbsolutePath();

				acquireFile(fileInUse, "put");

				String fileName = path + "/" + src;
				boolean fileExists = input.readBoolean();

				if (fileExists) {
					int size = input.readInt();
					byte[] bytes = new byte[size];
					FileOutputStream fos = new FileOutputStream(fileName);
					BufferedOutputStream bos = new BufferedOutputStream(fos);
					int offset = 0;
					int end = 0;

					while (offset < size) {
						if (!cmdID.get(cmd)) {
							end = ((offset + 1000) < size) ? 1000 : size - offset;
							input.readFully(bytes, offset, end);
							bos.write(bytes, offset, end);
							offset += end;
						} else {
							bytes = null;
							break;
						}
					}
					bos.close();
					if (bytes == null) {
						new File(path + "/" + src).delete();
					} else {
						out.writeUTF("File " + src + " has been sent.\n");
					}
				} else {
					out.writeUTF("Error: File does not exist.\n");
				}

				releaseFile(fileInUse);
			} catch (IOException e) {
				e.printStackTrace();
			}
		}

		public void pwd() {
			try {
				synchronized (this) {
					out.writeUTF(path + "\n");
				}
			} catch (IOException e) {
				e.printStackTrace();
			}
		}

		public synchronized void delete(String line) {
			File dir = new File(path + "/" + line);
			String fileInUse = dir.getAbsolutePath();

			acquireFile(fileInUse, "delete");

			try {
				if (dir.exists()) {
					deleteRecursive(dir);
					out.writeUTF("Deleted " + line + ".\n");
				} else {
					out.writeUTF("Error: File does not exist\n");
				}
			} catch (IOException e) {
				e.printStackTrace();
			}

			releaseFile(fileInUse);
		}

		// Returns true if a file operation is currently active on the given path
		private boolean isFileInUse(String fileInUse) {
			String status = fileStore.get(fileInUse);
			return status != null && (status.equals("delete") || status.equals("put") || status.equals("get"));
		}

		// Waits until no conflicting operation holds the file, then registers op
		private void acquireFile(String fileInUse, String op) {
			if (isFileInUse(fileInUse))
				System.out.println("Waiting for previous command on file to finish.");
			while (isFileInUse(fileInUse)) {
				try { Thread.sleep(10); } catch (InterruptedException ignored) {}
			}
			fileStore.put(fileInUse, op);
		}

		private void releaseFile(String fileInUse) {
			fileStore.remove(fileInUse);
		}

		// Silently deletes a file or directory tree without sending protocol messages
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
				cmdID.replace(cmd, true);
			} catch (IOException e) {
				e.printStackTrace();
			}
		}
	}

	public static void main(String[] args) {
		if (args.length < 2) {
			System.out.println("Usage: myftpserver <nport> <tport>");
			return;
		}
		int nport = Integer.parseInt(args[0]);
		int tport = Integer.parseInt(args[1]);
		new myftpserver(nport, tport);
	}
}
